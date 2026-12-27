package com.ToasterStudios.offgridblocks.placement;

import com.ToasterStudios.offgridblocks.collision.BlockShapes;
import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.mixin.BlockDisplayAccessor;
import com.ToasterStudios.offgridblocks.mixin.DisplayAccessor;
import com.ToasterStudios.offgridblocks.observer.OffGridObservers;
import com.mojang.math.Transformation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Spawns a paired {@link Display.BlockDisplay} (visual) and {@link OffGridBlockEntity} (collision)
 * representing one off-grid placement. Both get the same rotation about the middle of the block's
 * shape, so the hitbox is always exactly what the player sees.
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
    public static boolean place(ServerLevel world, Player player, BlockState state, Vec3 hit, Vec3 normal) {
        // Reject duplicate placements from the same player within a few ticks. A single right-click
        // can route here twice (block raycast + entity raycast) on the same OR consecutive ticks;
        // the window absorbs both. Vanilla hold-to-place repeats every ~4 ticks, so this doesn't
        // block intentional placement.
        long now = world.getGameTime();
        Long last = lastPlaceTick.get(player.getUUID());
        if (last != null && now - last < 3) {
            return false;
        }
        lastPlaceTick.put(player.getUUID(), now);

        float yaw = player.getYRot();
        float pitch = player.getXRot();

        Quaternionf freeRot = lookRotation(yaw, pitch);

        // Multi-block blocks (door, tall plant): two stacked halves, both tilted by the same freeRot
        // (rotation is never removed). The upper half is offset by the rotated +Y vector so it tracks.
        if (state.getBlock() instanceof DoorBlock) {
            BlockState lower = state.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState upper = state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            return placePair(world, lower, upper, hit, normal, freeRot, yaw, pitch, new Vec3(0, 1, 0));
        }
        if (state.getBlock() instanceof DoublePlantBlock) {
            BlockState lower = state.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState upper = state.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
            return placePair(world, lower, upper, hit, normal, freeRot, yaw, pitch, new Vec3(0, 1, 0));
        }
        if (state.getBlock() instanceof AbstractBedBlock) {
            // Foot first, then the head one step along the way the bed points, both tilted alike.
            BlockState foot = state.setValue(AbstractBedBlock.PART, BedPart.FOOT)
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
            BlockState bedHead = foot.setValue(AbstractBedBlock.PART, BedPart.HEAD);
            return placePair(world, foot, bedHead, hit, normal, freeRot, yaw, pitch, new Vec3(0, 0, -1));
        }

        // Pistons: orient the model so its FACE points along the look vector (head reuses this).
        if (state.getBlock() instanceof PistonBaseBlock) {
            state = state.setValue(BlockStateProperties.FACING, Direction.NORTH);
            OffGridBlockEntity pistonE = placeAt(world, state, centerAgainst(state, hit, normal),
                    faceAlong(player.getLookAngle()), yaw, pitch);
            if (pistonE == null) return false;
            // Drop a solid "sensor" into the redstone mirror at the piston's grid cell so wire /
            // components leading to it can power it (isPistonPowered reads this, minus the head side).
            BlockPos gridCell = BlockPos.containing(
                    pistonE.getX(), pistonE.getBlockCenter().y, pistonE.getZ());
            BlockPos sensor = ShadowBlockArea.allocateMirror(world,
                    Blocks.SMOOTH_STONE.defaultBlockState(), gridCell);
            pistonE.setPistonSensorPos(sensor);
            return true;
        }

        // Directional REDSTONE components (observer, repeater, comparator) keep the free tilt (rotation
        // is NEVER removed). Their blockstate facing is snapped to a cardinal so they FUNCTION in the
        // cardinal mirror, but the VISUAL still tilts via freeRot. Detection (getObserverFacing) uses
        // the SAME freeRot on the cardinal facing, so it matches the tilted visual eye exactly.
        if (state.getBlock() instanceof ObserverBlock) {
            Vec3 look = player.getLookAngle();
            state = state.setValue(BlockStateProperties.FACING, Direction.getApproximateNearest(look.x, look.y, look.z));
        } else if (state.getBlock() instanceof DiodeBlock) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, player.getDirection());
        }

        // Everything else — full cubes AND directional blocks (furnace, dispenser, logs, stairs,
        // etc.) — gets the free tilt. Directional blocks keep their default facing property and
        // simply render rotated by the quaternion.
        return placeOne(world, state, hit, normal, freeRot, yaw, pitch);
    }

    /** Place two halves of one block. {@code step} is where the second sits from the first, before turning. */
    private static boolean placePair(ServerLevel world, BlockState first, BlockState second,
                                     Vec3 hit, Vec3 normal, Quaternionf rotation,
                                     float yaw, float pitch, Vec3 step) {
        Vec3 center = centerAgainst(first, hit, normal);
        OffGridBlockEntity firstHalf = placeAt(world, first, center, rotation, yaw, pitch);
        if (firstHalf == null) return false;

        Vec3 between = step.add(BlockShapes.bounds(second).getCenter()).subtract(BlockShapes.bounds(first).getCenter());
        Vector3f turned = rotation.transform(new Vector3f((float) between.x, (float) between.y, (float) between.z));
        OffGridBlockEntity secondHalf = placeAt(world, second, center.add(turned.x, turned.y, turned.z), rotation, yaw, pitch);
        if (secondHalf == null) {
            // Roll back the first half if we can't place the pair.
            firstHalf.discardWithDisplay();
            return false;
        }

        // Link the two halves so breaking one removes both (and drops only one item).
        firstHalf.setSiblingUuid(secondHalf.getUUID());
        secondHalf.setSiblingUuid(firstHalf.getUUID());
        return true;
    }

    /**
     * Where the middle of the block goes: pushed out from the surface by half the block, so the clicked
     * side sits flush at the hit point, and centered on the hit point in the other two directions.
     */
    private static Vec3 centerAgainst(BlockState state, Vec3 hit, Vec3 normal) {
        AABB model = BlockShapes.bounds(state);
        double nx = Math.abs(normal.x), ny = Math.abs(normal.y), nz = Math.abs(normal.z);
        double size = nx > ny && nx > nz ? model.getXsize() : ny >= nz ? model.getYsize() : model.getZsize();
        return hit.add(normal.scale(size * 0.5));
    }

    private static boolean placeOne(ServerLevel world, BlockState state,
                                    Vec3 hit, Vec3 normal, Quaternionf rotation,
                                    float yaw, float pitch) {
        return placeAt(world, state, centerAgainst(state, hit, normal), rotation, yaw, pitch) != null;
    }

    /** Spawn a non-solid portal block (display + walk-through entity) centered at (cx,cy,cz). */
    public static void spawnPortalBlock(ServerLevel world, BlockState state, double cx, double cy, double cz) {
        OffGridBlockEntity e = spawnPair(world, state, new Vec3(cx, cy, cz), new Quaternionf());
        if (e == null) return;
        e.markAsPortal();
        world.addFreshEntity(e);
    }

    /**
     * Add the display and make (but not add) the matching solid entity, both with the middle of the
     * block's shape at {@code center} and turned about it by {@code rotation}.
     */
    private static @Nullable OffGridBlockEntity spawnPair(ServerLevel world, BlockState state, Vec3 center, Quaternionf rotation) {
        AABB model = BlockShapes.bounds(state);
        Vec3 pivot = model.getCenter();

        Display.BlockDisplay display = EntityTypes.BLOCK_DISPLAY.create(world, EntitySpawnReason.TRIGGERED);
        OffGridBlockEntity hitbox = ModEntities.OFF_GRID_BLOCK.create(world, EntitySpawnReason.TRIGGERED);
        if (display == null || hitbox == null) return null;

        Vector3f local = new Vector3f((float) pivot.x, (float) pivot.y, (float) pivot.z);
        Vector3f translation = new Vector3f(local).sub(rotation.transform(new Vector3f(local)));
        display.setPos(center.x - pivot.x, center.y - pivot.y, center.z - pivot.z);
        ((DisplayAccessor) display).offgridblocks$setTransformation(new Transformation(
                translation, new Quaternionf(rotation), new Vector3f(1f, 1f, 1f), new Quaternionf()));
        ((BlockDisplayAccessor) display).offgridblocks$setBlockState(state);
        world.addFreshEntity(display);

        hitbox.setPos(center.x, center.y - model.getYsize() * 0.5, center.z);
        hitbox.setRepresentedState(state);
        hitbox.setTilt(rotation, pivot, model.getYsize());
        hitbox.setDisplayUuid(display.getUUID());
        return hitbox;
    }

    private static @Nullable OffGridBlockEntity placeAt(ServerLevel world, BlockState state, Vec3 center,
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
        boolean skipShadow = state.getBlock() instanceof PistonBaseBlock
                || (state.getBlock() instanceof FallingBlock && !(state.getBlock() instanceof AnvilBlock))
                || state.getBlock() instanceof AbstractBedBlock;
        if (!skipShadow) {
            BlockPos shadowPos;
            if (isRedstoneType(state.getBlock())) {
                // Redstone components go in the position-preserving MIRROR so they connect to
                // neighbouring off-grid redstone (signals propagate, observers fire, lamps light).
                BlockPos gridCell = BlockPos.containing(centerX, centerY, centerZ);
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

        world.addFreshEntity(hitbox);
        // Fire any off-grid observer that visually faces this newly placed block.
        OffGridObservers.notifyChange(
                world, BlockPos.containing(centerX, centerY, centerZ));

        BlockSoundSet sounds = state.getSounds(world);
        sounds.placeSound().ifPresent(sound -> world.playSound(null, centerX, centerY, centerZ, sound,
                SoundSource.BLOCKS, 1.0f, 1.0f));

        return hitbox;
    }

    /** Blocks that participate in redstone — routed to the position-preserving mirror so they wire up. */
    private static boolean isRedstoneType(Block b) {
        return b instanceof RedStoneWireBlock
                || b instanceof DiodeBlock   // repeater, comparator
                || b instanceof ObserverBlock
                || b instanceof RedstoneTorchBlock          // incl. wall torch
                || b instanceof LeverBlock
                || b instanceof ButtonBlock
                || b instanceof BasePressurePlateBlock
                || b instanceof RedstoneLampBlock
                || b instanceof TargetBlock
                || b instanceof DaylightDetectorBlock
                || b instanceof TripWireHookBlock
                || b == Blocks.REDSTONE_BLOCK;
    }

    /**
     * Quaternion that rotates a default-FACING=NORTH block model so its face points along {@code look}.
     * Used for pistons/heads so the model's pushing face aligns with the push direction.
     */
    public static Quaternionf faceAlong(Vec3 look) {
        Vec3 n = look.normalize();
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
    public static OffGridBlockEntity spawnHeadless(ServerLevel world, BlockState state,
                                                   double cx, double cy, double cz,
                                                   Quaternionf rotation,
                                                   float motionYaw, float motionPitch) {
        OffGridBlockEntity entity = spawnPair(world, state, new Vec3(cx, cy, cz), rotation);
        if (entity == null) return null;
        entity.setPlacementRotation(motionYaw, motionPitch);
        world.addFreshEntity(entity);
        return entity;
    }

    /**
     * Find an existing off-grid block of the same block (ignoring transient state properties)
     * whose hitbox center is within a small epsilon of (cx, cy, cz). Used to dedup double-fired
     * placements. Returns null if none.
     */
    private static OffGridBlockEntity findExisting(ServerLevel world, BlockState state,
                                                   double cx, double cy, double cz) {
        double eps = 0.3;
        AABB around = new AABB(cx - eps, cy - eps, cz - eps, cx + eps, cy + eps, cz + eps);
        for (OffGridBlockEntity e : OffGridBlockEntity.find(world, around, ent -> true)) {
            if (!e.getRepresentedState().is(state.getBlock())) continue;
            Vec3 c = e.getBlockCenter();
            if (Math.abs(c.x - cx) < eps && Math.abs(c.y - cy) < eps && Math.abs(c.z - cz) < eps) {
                return e;
            }
        }
        return null;
    }
}
