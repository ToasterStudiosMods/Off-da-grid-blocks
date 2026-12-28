package com.ToasterStudios.offgridblocks.placement;

import com.ToasterStudios.offgridblocks.collision.BlockShapes;
import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.mixin.BlockDisplayEntityAccessor;
import com.ToasterStudios.offgridblocks.mixin.DisplayEntityAccessor;
import net.minecraft.block.AnvilBlock;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.TallPlantBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.state.property.Properties;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Spawns a paired {@link DisplayEntity.BlockDisplayEntity} (visual) and
 * {@link OffGridBlockEntity} (collision) representing one off-grid placement.
 *
 * Both get the same rotation about the middle of the block's shape, so the hitbox is always exactly
 * what the player sees.
 *
 * Multi-block blocks (doors, beds, tall plants) spawn two paired off-grid blocks
 * so the visual and hitbox are both correct.
 *
 * ============================================================================
 * !!! HARD RULE — NEVER REMOVE BLOCK ROTATION !!!
 * Every placed block MUST get a rotation (the free yaw/pitch tilt `freeRot`, or
 * the piston's faceAlong). This is THE core feature of the mod. Do NOT replace
 * a block's rotation with identity / grid-alignment to "fix" some other bug —
 * find another fix.
 * ============================================================================
 */
public final class OffGridPlacement {

    private OffGridPlacement() {}

    // Per-player same-tick guard. A right-click can fire placement at most once per tick; if we
    // get a second call in the same tick (block raycast + entity raycast both routing here), it's
    // a duplicate and must be rejected — otherwise we stack two beds/blocks offset from each other.
    private static final Map<UUID, Long> lastPlaceTick = new HashMap<>();

    /** The rotation given to (almost) every block: it faces wherever the player is looking. */
    public static Quaternionf lookRotation(float yaw, float pitch) {
        return new Quaternionf()
                .rotateY((float) Math.toRadians(-yaw))
                .rotateX((float) Math.toRadians(pitch));
    }

    /**
     * Place the given block centered on the clicked point and flush against the surface there.
     * {@code normal} is the direction that surface really faces, which can be any angle when it belongs
     * to another off-grid block. Returns true if at least one off-grid entity pair was spawned.
     */
    public static boolean place(ServerWorld world, PlayerEntity player,
                                BlockState state, Vec3d hit, Vec3d normal) {
        // Reject duplicate placements from the same player within a few ticks. A single right-click
        // can route here twice (block raycast + entity raycast) on the same OR consecutive ticks;
        // the window absorbs both. Vanilla hold-to-place repeats every ~4 ticks, so this doesn't
        // block intentional placement.
        long now = world.getTime();
        Long last = lastPlaceTick.get(player.getUuid());
        if (last != null && now - last < 3) {
            return false;
        }
        lastPlaceTick.put(player.getUuid(), now);

        float yaw = player.getYaw();
        float pitch = player.getPitch();

        Quaternionf freeRot = lookRotation(yaw, pitch);

        // Multi-block blocks (door, tall plant): two stacked halves, both tilted by the same freeRot
        // (rotation is never removed). The upper half is offset by the rotated +Y vector so it tracks.
        if (state.getBlock() instanceof DoorBlock) {
            BlockState lower = state.with(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState upper = state.with(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            return placePair(world, lower, upper, hit, normal, freeRot, yaw, pitch, new Vec3d(0, 1, 0));
        }
        if (state.getBlock() instanceof TallPlantBlock) {
            BlockState lower = state.with(TallPlantBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState upper = state.with(TallPlantBlock.HALF, DoubleBlockHalf.UPPER);
            return placePair(world, lower, upper, hit, normal, freeRot, yaw, pitch, new Vec3d(0, 1, 0));
        }
        if (state.getBlock() instanceof BedBlock) {
            // A bed BlockDisplay renders the COMPLETE 2-block bed, so ONE display is the whole visual
            // (two displays = two overlapping beds). Keep ROTATION via the free quaternion, and add a
            // SECOND collision-only hitbox so the whole bed is solid, not just one block.
            BlockState foot = state.with(BedBlock.PART, BedPart.FOOT).with(BedBlock.FACING, Direction.NORTH);
            BlockState head = foot.with(BedBlock.PART, BedPart.HEAD);
            Vec3d center = centerAgainst(foot, hit, normal);
            OffGridBlockEntity end1 = placeAt(world, foot, center, freeRot, yaw, pitch);
            if (end1 == null) return false;

            // The other half is one step along the way the bed points, turned with it.
            OffGridBlockEntity end2 = spawnHitboxOnly(world, head,
                    besideInModel(foot, head, new Vec3d(0, 0, -1), center, freeRot), freeRot);
            if (end2 != null) {
                end2.setPlacementRotation(yaw, pitch);
                world.spawnEntity(end2);
                end1.setSiblingUuid(end2.getUuid());
                end2.setSiblingUuid(end1.getUuid());
            }
            return true;
        }

        // Pistons: orient the model so its FACE points along the look vector (head reuses this).
        if (state.getBlock() instanceof net.minecraft.block.PistonBlock) {
            state = state.with(Properties.FACING, Direction.NORTH);
            OffGridBlockEntity pistonE = placeAt(world, state, centerAgainst(state, hit, normal),
                    faceAlong(player.getRotationVector()), yaw, pitch);
            if (pistonE == null) return false;
            // Drop a solid "sensor" into the redstone mirror at the piston's grid cell so wire /
            // components leading to it can power it (isPistonPowered reads this, minus the head side).
            BlockPos gridCell = BlockPos.ofFloored(
                    pistonE.getX(), pistonE.getBlockCenter().y, pistonE.getZ());
            BlockPos sensor = ShadowBlockArea.allocateMirror(world,
                    net.minecraft.block.Blocks.SMOOTH_STONE.getDefaultState(), gridCell);
            pistonE.setPistonSensorPos(sensor);
            return true;
        }

        // Directional REDSTONE components (observer, repeater, comparator) keep the free tilt (rotation
        // is NEVER removed). Their blockstate facing is snapped to a cardinal so they FUNCTION in the
        // cardinal mirror, but the VISUAL still tilts via freeRot. Detection (getObserverFacing) uses
        // the SAME freeRot on the cardinal facing, so it matches the tilted visual eye exactly.
        if (state.getBlock() instanceof net.minecraft.block.ObserverBlock) {
            Vec3d look = player.getRotationVector();
            state = state.with(Properties.FACING, Direction.getFacing(look.x, look.y, look.z));
        } else if (state.getBlock() instanceof net.minecraft.block.AbstractRedstoneGateBlock) {
            state = state.with(Properties.HORIZONTAL_FACING, player.getHorizontalFacing());
        }

        // Everything else — full cubes AND directional blocks (furnace, dispenser, logs, stairs,
        // etc.) — gets the free tilt. Directional blocks keep their default facing property and
        // simply render rotated by the quaternion.
        return placeOne(world, state, hit, normal, freeRot, yaw, pitch);
    }

    /** Place two halves of one block. {@code step} is where the second sits from the first, before turning. */
    private static boolean placePair(ServerWorld world, BlockState first, BlockState second,
                                     Vec3d hit, Vec3d normal, Quaternionf rotation,
                                     float yaw, float pitch, Vec3d step) {
        Vec3d center = centerAgainst(first, hit, normal);
        OffGridBlockEntity firstHalf = placeAt(world, first, center, rotation, yaw, pitch);
        if (firstHalf == null) return false;

        OffGridBlockEntity secondHalf = placeAt(world, second,
                besideInModel(first, second, step, center, rotation), rotation, yaw, pitch);
        if (secondHalf == null) {
            // Roll back the first half if we can't place the pair.
            firstHalf.discardWithDisplay();
            return false;
        }

        // Link the two halves so breaking one removes both (and drops only one item).
        firstHalf.setSiblingUuid(secondHalf.getUuid());
        secondHalf.setSiblingUuid(firstHalf.getUuid());
        return true;
    }

    /** The middle of a second block sitting {@code step} from the first, when both are turned together. */
    private static Vec3d besideInModel(BlockState first, BlockState second, Vec3d step, Vec3d firstCenter, Quaternionf rotation) {
        Vec3d between = step.add(BlockShapes.bounds(second).getCenter()).subtract(BlockShapes.bounds(first).getCenter());
        Vector3f turned = rotation.transform(between.toVector3f());
        return firstCenter.add(turned.x, turned.y, turned.z);
    }

    /**
     * Where the middle of the block goes: pushed out from the surface by half the block, so the clicked
     * side sits flush at the hit point, and centered on the hit point in the other two directions.
     */
    private static Vec3d centerAgainst(BlockState state, Vec3d hit, Vec3d normal) {
        Box model = BlockShapes.bounds(state);
        double nx = Math.abs(normal.x), ny = Math.abs(normal.y), nz = Math.abs(normal.z);
        double size = nx > ny && nx > nz ? model.getLengthX() : ny >= nz ? model.getLengthY() : model.getLengthZ();
        return hit.add(normal.multiply(size * 0.5));
    }

    private static boolean placeOne(ServerWorld world, BlockState state,
                                    Vec3d hit, Vec3d normal, Quaternionf rotation,
                                    float yaw, float pitch) {
        return placeAt(world, state, centerAgainst(state, hit, normal), rotation, yaw, pitch) != null;
    }

    /** Spawn a non-solid portal block (display + walk-through entity) centered at (cx,cy,cz). */
    public static void spawnPortalBlock(ServerWorld world, BlockState state, double cx, double cy, double cz) {
        OffGridBlockEntity e = spawnPair(world, state, new Vec3d(cx, cy, cz), new Quaternionf());
        if (e == null) return;
        e.markAsPortal();
        world.spawnEntity(e);
    }

    /** Make (but not add) the solid entity, with the middle of the block's shape at {@code center} and turned about it. */
    private static @Nullable OffGridBlockEntity spawnHitboxOnly(ServerWorld world, BlockState state, Vec3d center, Quaternionf rotation) {
        OffGridBlockEntity hitbox = ModEntities.OFF_GRID_BLOCK.create(world);
        if (hitbox == null) return null;
        Box model = BlockShapes.bounds(state);
        hitbox.setPosition(center.x, center.y - model.getLengthY() * 0.5, center.z);
        hitbox.setRepresentedState(state);
        hitbox.setTilt(rotation, model.getCenter(), model.getLengthY());
        return hitbox;
    }

    /** Add the display and make (but not add) the matching solid entity, both in the same place at the same angle. */
    private static @Nullable OffGridBlockEntity spawnPair(ServerWorld world, BlockState state, Vec3d center, Quaternionf rotation) {
        DisplayEntity.BlockDisplayEntity display = EntityType.BLOCK_DISPLAY.create(world);
        OffGridBlockEntity hitbox = spawnHitboxOnly(world, state, center, rotation);
        if (display == null || hitbox == null) return null;

        Vec3d pivot = BlockShapes.bounds(state).getCenter();
        Vector3f local = pivot.toVector3f();
        Vector3f translation = new Vector3f(local).sub(rotation.transform(new Vector3f(local)));
        display.setPosition(center.x - pivot.x, center.y - pivot.y, center.z - pivot.z);
        ((DisplayEntityAccessor) display).offgridblocks$setTransformation(new AffineTransformation(
                translation, new Quaternionf(rotation), new Vector3f(1f, 1f, 1f), new Quaternionf()));
        ((BlockDisplayEntityAccessor) display).offgridblocks$setBlockState(state);
        world.spawnEntity(display);
        hitbox.setDisplayUuid(display.getUuid());
        return hitbox;
    }

    private static @Nullable OffGridBlockEntity placeAt(ServerWorld world, BlockState state, Vec3d center,
                                                        Quaternionf rotation, float yaw, float pitch) {
        double centerX = center.x, centerY = center.y, centerZ = center.z;

        // Dedup: if an identical off-grid block already sits essentially here, reuse it instead of
        // spawning a duplicate. Protects against double-fired placement (which was stacking two beds).
        OffGridBlockEntity existing = findExisting(world, state, centerX, centerY, centerZ);
        if (existing != null) return existing;

        OffGridBlockEntity hitbox = spawnPair(world, state, center, rotation);
        if (hitbox == null) return null;
        hitbox.setPlacementRotation(yaw, pitch);

        // Skip the shadow block for:
        //  - Pistons: driven entirely by our own tick logic; a shadow would sync extended=false back.
        //  - Falling blocks (sand, gravel, concrete powder): nothing to interact with, and the copy could fall.
        //    Anvils do need one, or their screen closes at once; the support under each slot holds them up.
        //  - Beds: sleeping is handled directly.
        boolean skipShadow = state.getBlock() instanceof net.minecraft.block.PistonBlock
                || (state.getBlock() instanceof net.minecraft.block.FallingBlock && !(state.getBlock() instanceof AnvilBlock))
                || state.getBlock() instanceof BedBlock; // bed sleep is handled directly, no shadow needed
        if (!skipShadow) {
            BlockPos shadowPos;
            if (isRedstoneType(state.getBlock())) {
                // Redstone components go in the position-preserving MIRROR so they connect to
                // neighbouring off-grid redstone (signals propagate, observers fire, lamps light).
                BlockPos gridCell = BlockPos.ofFloored(centerX, centerY, centerZ);
                shadowPos = ShadowBlockArea.allocateMirror(world, state, gridCell);
            } else {
                shadowPos = ShadowBlockArea.allocate(world, state);
            }
            if (shadowPos != null) {
                hitbox.setShadowPos(shadowPos);
            }
        }

        // Luminous blocks: place an invisible light block at the grid cell so the area lights up.
        BlockPos lightPos = OffGridLight.placeFor(world, state, centerX, centerY, centerZ);
        if (lightPos != null) {
            hitbox.setLightPos(lightPos);
        }

        world.spawnEntity(hitbox);
        // Fire any off-grid observer that visually faces this newly placed block.
        com.ToasterStudios.offgridblocks.observer.OffGridObservers.notifyChange(
                world, BlockPos.ofFloored(centerX, centerY, centerZ));

        world.playSound(null,
                BlockPos.ofFloored(centerX, centerY, centerZ),
                state.getSoundGroup().getPlaceSound(),
                SoundCategory.BLOCKS, 1.0f, 1.0f);

        return hitbox;
    }

    /** Blocks that participate in redstone — routed to the position-preserving mirror so they wire up. */
    private static boolean isRedstoneType(net.minecraft.block.Block b) {
        return b instanceof net.minecraft.block.RedstoneWireBlock
                || b instanceof net.minecraft.block.AbstractRedstoneGateBlock   // repeater, comparator
                || b instanceof net.minecraft.block.ObserverBlock
                || b instanceof net.minecraft.block.RedstoneTorchBlock          // incl. wall torch
                || b instanceof net.minecraft.block.LeverBlock
                || b instanceof net.minecraft.block.ButtonBlock
                || b instanceof net.minecraft.block.AbstractPressurePlateBlock
                || b instanceof net.minecraft.block.RedstoneLampBlock
                || b instanceof net.minecraft.block.TargetBlock
                || b instanceof net.minecraft.block.DaylightDetectorBlock
                || b instanceof net.minecraft.block.TripwireHookBlock
                || b == net.minecraft.block.Blocks.REDSTONE_BLOCK;
    }

    /**
     * Quaternion that rotates a default-FACING=NORTH block model so its face points along {@code look}.
     * Used for pistons/heads so the model's pushing face aligns with the push direction.
     */
    public static Quaternionf faceAlong(Vec3d look) {
        Vec3d n = look.normalize();
        // Antiparallel (looking due south): rotationTo would pick an arbitrary axis and may flip the
        // model upside-down. Force a clean 180° yaw so it stays upright.
        if (n.z > 0.9999) {
            return new Quaternionf().rotateY((float) Math.PI);
        }
        return new Quaternionf().rotationTo(0f, 0f, -1f, (float) n.x, (float) n.y, (float) n.z);
    }

    /**
     * Spawn a paired BlockDisplay + OffGridBlockEntity centered at (cx, cy, cz) with an explicit
     * display rotation. No shadow block, no place sound — used for piston heads. The entity stores
     * {@code motionYaw/motionPitch} so its tick logic can derive a motion direction.
     */
    public static OffGridBlockEntity spawnHeadless(ServerWorld world, BlockState state,
                                                   double cx, double cy, double cz,
                                                   Quaternionf rotation,
                                                   float motionYaw, float motionPitch) {
        OffGridBlockEntity entity = spawnPair(world, state, new Vec3d(cx, cy, cz), rotation);
        if (entity == null) return null;
        entity.setPlacementRotation(motionYaw, motionPitch);
        world.spawnEntity(entity);
        return entity;
    }

    /**
     * Find an existing off-grid block of the same block (ignoring transient state properties)
     * whose hitbox center is within a small epsilon of (cx, cy, cz). Used to dedup double-fired
     * placements. Returns null if none.
     */
    private static OffGridBlockEntity findExisting(ServerWorld world, BlockState state,
                                                   double cx, double cy, double cz) {
        double eps = 0.3;
        Box around = new Box(cx - eps, cy - eps, cz - eps, cx + eps, cy + eps, cz + eps);
        for (OffGridBlockEntity e : OffGridBlockEntity.find(world, around, ent -> true)) {
            if (!e.getRepresentedState().isOf(state.getBlock())) continue;
            Vec3d c = e.getBlockCenter();
            if (Math.abs(c.x - cx) < eps && Math.abs(c.y - cy) < eps && Math.abs(c.z - cz) < eps) {
                return e;
            }
        }
        return null;
    }
}
