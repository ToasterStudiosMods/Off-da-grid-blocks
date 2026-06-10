package com.ToasterStudios.offgridblocks.placement;

import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.mixin.BlockDisplayEntityAccessor;
import com.ToasterStudios.offgridblocks.mixin.DisplayEntityAccessor;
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
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Spawns a paired {@link DisplayEntity.BlockDisplayEntity} (visual) and
 * {@link OffGridBlockEntity} (collision) representing one off-grid placement.
 *
 * Sizing uses the actual block's outline AABB so slabs, fences, carpets, etc.
 * get a hitbox that matches what the player sees, not a default 1×1×1.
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

    /**
     * Place the given block centered on (X/Z, perpendicular to the face) and flush against the clicked face.
     * Returns true if at least one off-grid entity pair was spawned.
     */
    public static boolean place(ServerWorld world, PlayerEntity player,
                                BlockState state, Vec3d hit, Direction face) {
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

        // Free yaw/pitch tilt — the off-grid "rotation" applied to (almost) every block.
        Quaternionf freeRot = new Quaternionf()
                .rotateY((float) Math.toRadians(-yaw))
                .rotateX((float) Math.toRadians(pitch));

        // Multi-block blocks (door, tall plant): two stacked halves, both tilted by the same freeRot
        // (rotation is never removed). The upper half is offset by the rotated +Y vector so it tracks.
        if (state.getBlock() instanceof DoorBlock) {
            BlockState lower = state.with(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState upper = state.with(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            return placePair(world, lower, upper, hit, face, freeRot, yaw, pitch, new Vec3d(0, 1, 0));
        }
        if (state.getBlock() instanceof TallPlantBlock) {
            BlockState lower = state.with(TallPlantBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState upper = state.with(TallPlantBlock.HALF, DoubleBlockHalf.UPPER);
            return placePair(world, lower, upper, hit, face, freeRot, yaw, pitch, new Vec3d(0, 1, 0));
        }
        if (state.getBlock() instanceof BedBlock) {
            // A bed BlockDisplay renders the COMPLETE 2-block bed, so ONE display is the whole visual
            // (two displays = two overlapping beds). Keep ROTATION via the free quaternion, and add a
            // SECOND collision-only hitbox so the whole bed is solid, not just one block.
            BlockState bedState = state.with(BedBlock.PART, BedPart.FOOT).with(BedBlock.FACING, Direction.NORTH);
            OffGridBlockEntity end1 = placeOneAndReturn(world, bedState, hit, face, freeRot, yaw, pitch);
            if (end1 == null) return false;

            // The bed's length runs along its FACING axis (NORTH ref = (0,0,-1)); the second block is
            // one step along that axis, rotated by the same tilt so it tracks the visual.
            Vector3f len = new Vector3f(0f, 0f, -1f);
            freeRot.transform(len);
            Vec3d hit2 = hit.add(len.x, len.y, len.z);
            OffGridBlockEntity end2 = spawnCollisionOnly(world, bedState, hit2, face);
            if (end2 != null) {
                end1.setSiblingUuid(end2.getUuid());
                end2.setSiblingUuid(end1.getUuid());
            }
            return true;
        }

        // Pistons: orient the model so its FACE points along the look vector (head reuses this).
        if (state.getBlock() instanceof net.minecraft.block.PistonBlock) {
            state = state.with(Properties.FACING, Direction.NORTH);
            OffGridBlockEntity pistonE = placeOneAndReturn(world, state, hit, face,
                    faceAlong(player.getRotationVector()), yaw, pitch);
            if (pistonE == null) return false;
            // Drop a solid "sensor" into the redstone mirror at the piston's grid cell so wire /
            // components leading to it can power it (isPistonPowered reads this, minus the head side).
            BlockPos gridCell = BlockPos.ofFloored(
                    pistonE.getX(), pistonE.getBoundingBox().getCenter().y, pistonE.getZ());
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
        return placeOne(world, state, hit, face, freeRot, yaw, pitch);
    }

    private static boolean placePair(ServerWorld world, BlockState first, BlockState second,
                                     Vec3d hit, Direction face, Quaternionf rotation,
                                     float yaw, float pitch, Vec3d secondLocalOffset) {
        OffGridBlockEntity firstHalf = placeOneAndReturn(world, first, hit, face, rotation, yaw, pitch);
        if (firstHalf == null) return false;

        Vector3f offset = new Vector3f((float) secondLocalOffset.x, (float) secondLocalOffset.y, (float) secondLocalOffset.z);
        rotation.transform(offset);
        Vec3d secondHit = hit.add(offset.x, offset.y, offset.z);
        OffGridBlockEntity secondHalf = placeOneAndReturn(world, second, secondHit, face, rotation, yaw, pitch);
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

    private static boolean placeOne(ServerWorld world, BlockState state,
                                    Vec3d hit, Direction face, Quaternionf rotation,
                                    float yaw, float pitch) {
        return placeOneAndReturn(world, state, hit, face, rotation, yaw, pitch) != null;
    }

    /** Spawn a non-solid portal block (display + walk-through entity) centered at (cx,cy,cz). */
    public static void spawnPortalBlock(ServerWorld world, BlockState state, double cx, double cy, double cz) {
        Box mb = getModelAabb(state, world);
        double lcx = (mb.minX + mb.maxX) * 0.5, lcy = (mb.minY + mb.maxY) * 0.5, lcz = (mb.minZ + mb.maxZ) * 0.5;
        double sy = mb.maxY - mb.minY;

        DisplayEntity.BlockDisplayEntity display = EntityType.BLOCK_DISPLAY.create(world);
        if (display == null) return;
        display.setPosition(cx - lcx, cy - lcy, cz - lcz);
        AffineTransformation t = new AffineTransformation(
                new Vector3f(), new Quaternionf(), new Vector3f(1, 1, 1), new Quaternionf());
        ((DisplayEntityAccessor) display).offgridblocks$setTransformation(t);
        ((BlockDisplayEntityAccessor) display).offgridblocks$setBlockState(state);
        world.spawnEntity(display);

        OffGridBlockEntity e = ModEntities.OFF_GRID_BLOCK.create(world);
        if (e == null) { display.discard(); return; }
        e.setPosition(cx, cy - sy * 0.5, cz);
        e.setRepresentedState(state);
        e.setDisplayUuid(display.getUuid());
        e.markAsPortal();
        world.spawnEntity(e);
    }

    /** Spawn a collision-only off-grid hitbox (no BlockDisplay, no shadow) sized to {@code state}. */
    private static OffGridBlockEntity spawnCollisionOnly(ServerWorld world, BlockState state, Vec3d hit, Direction face) {
        Box modelBox = getModelAabb(state, world);
        double sy = modelBox.maxY - modelBox.minY;
        double centerX = hit.x + face.getOffsetX() * 0.5 * (modelBox.maxX - modelBox.minX);
        double centerY = hit.y + face.getOffsetY() * 0.5 * sy;
        double centerZ = hit.z + face.getOffsetZ() * 0.5 * (modelBox.maxZ - modelBox.minZ);

        OffGridBlockEntity existing = findExisting(world, state, centerX, centerY, centerZ);
        if (existing != null) return existing;

        OffGridBlockEntity hitbox = ModEntities.OFF_GRID_BLOCK.create(world);
        if (hitbox == null) return null;
        hitbox.setPosition(centerX, centerY - sy * 0.5, centerZ);
        hitbox.setRepresentedState(state);
        world.spawnEntity(hitbox);
        return hitbox;
    }

    private static OffGridBlockEntity placeOneAndReturn(ServerWorld world, BlockState state,
                                                       Vec3d hit, Direction face, Quaternionf rotation,
                                                       float yaw, float pitch) {
        Box modelBox = getModelAabb(state, world);

        double sx = modelBox.maxX - modelBox.minX;
        double sy = modelBox.maxY - modelBox.minY;
        double sz = modelBox.maxZ - modelBox.minZ;
        double localCx = (modelBox.minX + modelBox.maxX) * 0.5;
        double localCy = (modelBox.minY + modelBox.maxY) * 0.5;
        double localCz = (modelBox.minZ + modelBox.maxZ) * 0.5;

        // World-space block CENTER. For the face axis, push outward by half the block's extent
        // (so the block's clicked-side face sits flush at hit). For perpendicular axes, center on hit.
        double centerX = hit.x + face.getOffsetX() * 0.5 * sx;
        double centerY = hit.y + face.getOffsetY() * 0.5 * sy;
        double centerZ = hit.z + face.getOffsetZ() * 0.5 * sz;

        // Dedup: if an identical off-grid block already sits essentially here, reuse it instead of
        // spawning a duplicate. Protects against double-fired placement (which was stacking two beds).
        OffGridBlockEntity existing = findExisting(world, state, centerX, centerY, centerZ);
        if (existing != null) return existing;

        double displayX = centerX - localCx;
        double displayY = centerY - localCy;
        double displayZ = centerZ - localCz;

        DisplayEntity.BlockDisplayEntity display = EntityType.BLOCK_DISPLAY.create(world);
        if (display == null) return null;
        display.setPosition(displayX, displayY, displayZ);

        Vector3f localCenterV = new Vector3f((float) localCx, (float) localCy, (float) localCz);
        Vector3f rotatedCenter = new Vector3f(localCenterV);
        rotation.transform(rotatedCenter);
        Vector3f translation = new Vector3f(localCenterV).sub(rotatedCenter);

        AffineTransformation transformation = new AffineTransformation(
                translation,
                new Quaternionf(rotation),
                new Vector3f(1f, 1f, 1f),
                new Quaternionf()
        );
        ((DisplayEntityAccessor) display).offgridblocks$setTransformation(transformation);
        ((BlockDisplayEntityAccessor) display).offgridblocks$setBlockState(state);
        world.spawnEntity(display);

        OffGridBlockEntity hitbox = ModEntities.OFF_GRID_BLOCK.create(world);
        if (hitbox == null) {
            display.discard();
            return null;
        }
        hitbox.setPosition(centerX, centerY - sy * 0.5, centerZ);
        hitbox.setRepresentedState(state);
        hitbox.setDisplayUuid(display.getUuid());
        hitbox.setPlacementRotation(yaw, pitch);

        // Skip the shadow block for:
        //  - Pistons: driven entirely by our own tick logic; a shadow would sync extended=false back.
        //  - Falling blocks (sand, gravel, concrete powder, anvil): the shadow copy would fall in the
        //    open shadow region, become air, and make the off-grid copy delete itself.
        // Neither needs a BlockEntity / interaction, so neither needs a shadow.
        boolean skipShadow = state.getBlock() instanceof net.minecraft.block.PistonBlock
                || state.getBlock() instanceof net.minecraft.block.FallingBlock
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
        Box modelBox = getModelAabb(state, world);
        double sy = modelBox.maxY - modelBox.minY;
        double localCx = (modelBox.minX + modelBox.maxX) * 0.5;
        double localCy = (modelBox.minY + modelBox.maxY) * 0.5;
        double localCz = (modelBox.minZ + modelBox.maxZ) * 0.5;

        DisplayEntity.BlockDisplayEntity display = EntityType.BLOCK_DISPLAY.create(world);
        if (display == null) return null;
        display.setPosition(cx - localCx, cy - localCy, cz - localCz);

        Vector3f localCenterV = new Vector3f((float) localCx, (float) localCy, (float) localCz);
        Vector3f rotatedCenter = new Vector3f(localCenterV);
        rotation.transform(rotatedCenter);
        Vector3f translation = new Vector3f(localCenterV).sub(rotatedCenter);
        AffineTransformation transformation = new AffineTransformation(
                translation, new Quaternionf(rotation), new Vector3f(1, 1, 1), new Quaternionf());
        ((DisplayEntityAccessor) display).offgridblocks$setTransformation(transformation);
        ((BlockDisplayEntityAccessor) display).offgridblocks$setBlockState(state);
        world.spawnEntity(display);

        OffGridBlockEntity entity = ModEntities.OFF_GRID_BLOCK.create(world);
        if (entity == null) { display.discard(); return null; }
        entity.setPosition(cx, cy - sy * 0.5, cz);
        entity.setRepresentedState(state);
        entity.setDisplayUuid(display.getUuid());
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
        for (OffGridBlockEntity e : world.getEntitiesByClass(OffGridBlockEntity.class, around, ent -> true)) {
            if (!e.getRepresentedState().isOf(state.getBlock())) continue;
            Box b = e.getBoundingBox();
            double ex = (b.minX + b.maxX) * 0.5;
            double ey = (b.minY + b.maxY) * 0.5;
            double ez = (b.minZ + b.maxZ) * 0.5;
            if (Math.abs(ex - cx) < eps && Math.abs(ey - cy) < eps && Math.abs(ez - cz) < eps) {
                return e;
            }
        }
        return null;
    }

    /**
     * Determine which face of an axis-aligned box was hit (used when stacking onto an existing off-grid block).
     */
    public static Direction faceFromHit(Vec3d hit, Box box) {
        double eps = 1.0e-3;
        if (Math.abs(hit.x - box.minX) < eps) return Direction.WEST;
        if (Math.abs(hit.x - box.maxX) < eps) return Direction.EAST;
        if (Math.abs(hit.y - box.minY) < eps) return Direction.DOWN;
        if (Math.abs(hit.y - box.maxY) < eps) return Direction.UP;
        if (Math.abs(hit.z - box.minZ) < eps) return Direction.NORTH;
        if (Math.abs(hit.z - box.maxZ) < eps) return Direction.SOUTH;

        double cx = (box.minX + box.maxX) * 0.5;
        double cy = (box.minY + box.maxY) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;
        double dx = hit.x - cx, dy = hit.y - cy, dz = hit.z - cz;
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        if (ax >= ay && ax >= az) return dx > 0 ? Direction.EAST : Direction.WEST;
        if (ay >= az) return dy > 0 ? Direction.UP : Direction.DOWN;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * Block's outline AABB in local model space ([0,1]³ for most blocks).
     */
    public static Box getModelAabb(BlockState state, BlockView world) {
        VoxelShape shape = state.getOutlineShape(world, BlockPos.ORIGIN);
        if (shape.isEmpty()) return new Box(0, 0, 0, 1, 1, 1);
        return shape.getBoundingBox();
    }
}
