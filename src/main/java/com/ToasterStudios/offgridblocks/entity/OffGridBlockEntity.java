package com.ToasterStudios.offgridblocks.entity;

import com.ToasterStudios.offgridblocks.collision.BlockShapes;
import com.ToasterStudios.offgridblocks.collision.Contact;
import com.ToasterStudios.offgridblocks.collision.TiltedShape;
import com.ToasterStudios.offgridblocks.mixin.BlockDisplayEntityAccessor;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import com.ToasterStudios.offgridblocks.placement.ShadowBlockArea;
import net.minecraft.block.BedBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.block.PistonBlock;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtFloat;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryEntryLookup;
import net.minecraft.inventory.Inventory;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The solid, clickable half of an off-grid block. The visible half is a paired BlockDisplay whose
 * UUID is stored here.
 *
 * <p>It carries the same rotation as the display, and a block-space point {@code p} is in the world
 * at {@code position + origin + rotation * p}. Collision, the crosshair and the outline all work
 * from that, so they line up with what you see. {@link #getBoundingBox()} is only the upright box
 * around the tilted shape, which the game needs for finding nearby entities.
 */
public class OffGridBlockEntity extends Entity {

    private static final TrackedData<BlockState> BLOCK_STATE =
            DataTracker.registerData(OffGridBlockEntity.class, TrackedDataHandlerRegistry.BLOCK_STATE);
    private static final TrackedData<Quaternionf> BLOCK_ROTATION =
            DataTracker.registerData(OffGridBlockEntity.class, TrackedDataHandlerRegistry.QUATERNIONF);
    private static final TrackedData<Vector3f> BLOCK_ORIGIN =
            DataTracker.registerData(OffGridBlockEntity.class, TrackedDataHandlerRegistry.VECTOR3F);

    /** Everything worked out from the block and its rotation. Rebuilt only when one of those changes. */
    private record Geometry(VoxelShape outline, TiltedShape tiltedOutline, TiltedShape tiltedCollision,
                            Vec3d center, Vec3d size) {}

    private @Nullable Geometry geometry;
    /** The display-less half of a bed from a version with upright hitboxes: takes its angle from the other half. */
    private boolean bedHalfNeedsTilt;

    private UUID displayUuid;
    private BlockPos shadowPos; // null if this block doesn't need a real BlockEntity
    private UUID siblingUuid;   // for multi-block blocks (doors, beds, tall plants): the other half
    private BlockPos lightPos;  // real-world invisible light block for luminous blocks, null otherwise

    // Placement orientation, persisted so we can derive a "forward" vector after world reload.
    private float placementYaw = 0f;
    private float placementPitch = 0f;

    // Portal blocks (nether_portal): non-solid, teleport players who stand in them.
    private boolean isPortal = false;

    // Observer: counts down a manual output pulse (set the mirror observer POWERED for a couple ticks).
    private int observerPulseTicks = 0;

    // Piston body fields (only meaningful when representedState is a PistonBlock).
    private UUID pistonHeadUuid;
    // A solid "sensor" block in the redstone mirror at the piston's grid cell. Redstone wire /
    // components leading to the piston power this sensor; we read its received power (minus the
    // head side) to decide if the piston fires.
    private BlockPos pistonSensorPos;
    // A neutral GLASS stand-in in the mirror at this block's grid cell, added only when an observer
    // is nearby, so observers can detect this (non-redstone) block being placed / broken.
    private BlockPos mirrorStandInPos;
    // Piston head field: the body that owns this head, so the head self-removes if the body is gone.
    private UUID pistonBodyUuid;

    // Piston head fields (only meaningful when this entity IS a piston head, isPistonHead=true).
    private boolean isPistonHead = false;
    /** Animation tick counter, advances toward {@link #PISTON_ANIM_TICKS} during extend/retract. */
    private int extensionTick = 0;
    /** +1 = extending, -1 = retracting, 0 = idle. */
    private int extensionDir = 0;
    private static final int PISTON_ANIM_TICKS = 5;
    // Total distance the head travels. Slightly under a full block so the head arm stays snug
    // against the body instead of leaving a visible gap (~0.15 pullback).
    private static final double PISTON_EXTEND_DISTANCE = 0.85;
    private static final double PISTON_STEP = PISTON_EXTEND_DISTANCE / PISTON_ANIM_TICKS;
    // Vanilla is 12. Raised to effectively-unlimited; it still caps the loops so a runaway
    // can't hard-lock the server. Lower it back toward 12 if huge pushes ever lag.
    private static final int PISTON_PUSH_LIMIT = 100_000;

    /** Off-grid blocks this head is currently shoving forward; collected when extension begins. */
    private final java.util.List<UUID> pushedUuids = new java.util.ArrayList<>();
    private boolean pushedCollected = false;
    /** Sticky pistons pull these blocks back on retraction (slime/honey drag extras). */
    private final java.util.List<UUID> pulledUuids = new java.util.ArrayList<>();
    private boolean pulledCollected = false;
    private boolean pistonSticky = false;

    public OffGridBlockEntity(EntityType<? extends OffGridBlockEntity> type, World world) {
        super(type, world);
        this.setNoGravity(true);
        this.intersectionChecked = true;
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        builder.add(BLOCK_STATE, Blocks.STONE.getDefaultState());
        builder.add(BLOCK_ROTATION, new Quaternionf());
        builder.add(BLOCK_ORIGIN, new Vector3f(-0.5f, 0f, -0.5f));
    }

    public BlockState getRepresentedState() {
        return this.dataTracker.get(BLOCK_STATE);
    }

    public void setRepresentedState(BlockState state) {
        this.dataTracker.set(BLOCK_STATE, state);
        geometryChanged();
    }

    // --- Shape: follows the block's own shape at the angle it's drawn at ---

    /**
     * Turn the block about {@code pivot}, a point in the block's own 0..1 space (the middle of its shape).
     * That point ends up {@code height / 2} above this entity, which is where older versions of the mod
     * put it too, so blocks saved by them stay in place.
     */
    public void setTilt(Quaternionf rotation, Vec3d pivot, double height) {
        Vector3f turned = rotation.transform(new Vector3f((float) pivot.x, (float) pivot.y, (float) pivot.z));
        this.dataTracker.set(BLOCK_ROTATION, new Quaternionf(rotation));
        this.dataTracker.set(BLOCK_ORIGIN, new Vector3f(0f, (float) (height * 0.5), 0f).sub(turned));
        geometryChanged();
    }

    public Quaternionf getBlockRotation() {
        return this.dataTracker.get(BLOCK_ROTATION);
    }

    public Vector3f getBlockOrigin() {
        return this.dataTracker.get(BLOCK_ORIGIN);
    }

    private void geometryChanged() {
        this.geometry = null;
        this.setBoundingBox(this.calculateBoundingBox());
    }

    private Geometry geometry() {
        if (this.geometry == null) {
            BlockState state = getRepresentedState();
            Quaterniond rotation = new Quaterniond(getBlockRotation()).normalize();
            Vector3f o = getBlockOrigin();
            VoxelShape outline = BlockShapes.outline(state);
            Box b = outline.getBoundingBox();
            Vector3d c = rotation.transform(new Vector3d(b.getCenter().x, b.getCenter().y, b.getCenter().z));
            this.geometry = new Geometry(outline,
                    TiltedShape.of(BlockShapes.boxes(outline), rotation, o.x(), o.y(), o.z()),
                    TiltedShape.of(BlockShapes.collision(state), rotation, o.x(), o.y(), o.z()),
                    new Vec3d(c.x + o.x(), c.y + o.y(), c.z + o.z()),
                    new Vec3d(b.getLengthX(), b.getLengthY(), b.getLengthZ()));
        }
        return this.geometry;
    }

    @Override
    protected Box calculateBoundingBox() {
        if (this.dataTracker == null) return super.calculateBoundingBox(); // still inside Entity's constructor
        TiltedShape s = geometry().tiltedOutline;
        Vec3d at = this.getPos();
        return new Box(at.x + s.minX, at.y + s.minY, at.z + s.minZ, at.x + s.maxX, at.y + s.maxY, at.z + s.maxZ);
    }

    /** Relative to {@link #getPos()}. */
    public TiltedShape getCollisionTiltedShape() {
        return geometry().tiltedCollision;
    }

    /** Relative to {@link #getPos()}. */
    public TiltedShape getOutlineTiltedShape() {
        return geometry().tiltedOutline;
    }

    /** The untilted outline, for drawing with the block's rotation applied. */
    public VoxelShape getOutlineVoxelShape() {
        return geometry().outline;
    }

    /** The middle of the block as drawn. */
    public Vec3d getBlockCenter() {
        return this.getPos().add(geometry().center);
    }

    /** The box this block would fill if it weren't tilted. Redstone, pistons and portals reason in these. */
    public Box getUprightBox() {
        Vec3d size = geometry().size;
        return Box.of(getBlockCenter(), size.x, size.y, size.z);
    }

    /** Off-grid blocks whose untilted box touches {@code area}. */
    public static List<OffGridBlockEntity> find(World level, Box area, Predicate<OffGridBlockEntity> filter) {
        return level.getEntitiesByClass(OffGridBlockEntity.class, area.expand(1.0),
                e -> filter.test(e) && e.getUprightBox().intersects(area));
    }

    /** Where a line first touches this block's real surface, or null. */
    public @Nullable Contact raycast(Vec3d from, Vec3d to) {
        Contact hit = new Contact();
        getOutlineTiltedShape().raycast(from.x - getX(), from.y - getY(), from.z - getZ(),
                to.x - from.x, to.y - from.y, to.z - from.z, hit);
        return hit.hit ? hit : null;
    }

    /** Which way the surface faces at a point on it. */
    public Vec3d surfaceNormal(Vec3d point) {
        double[] n = geometry().tiltedOutline.normalAt(point.x - getX(), point.y - getY(), point.z - getZ());
        return new Vec3d(n[0], n[1], n[2]);
    }

    @Override
    public void onTrackedDataSet(TrackedData<?> data) {
        super.onTrackedDataSet(data);
        if (BLOCK_STATE.equals(data) || BLOCK_ROTATION.equals(data) || BLOCK_ORIGIN.equals(data)) geometryChanged();
    }

    public UUID getDisplayUuid() {
        return this.displayUuid;
    }

    public void setDisplayUuid(UUID uuid) {
        this.displayUuid = uuid;
    }

    public BlockPos getShadowPos() {
        return this.shadowPos;
    }

    public void setShadowPos(BlockPos pos) {
        this.shadowPos = pos;
    }

    public void setPistonSensorPos(BlockPos pos) {
        this.pistonSensorPos = pos;
    }

    public BlockPos getMirrorStandInPos() {
        return this.mirrorStandInPos;
    }

    public void setMirrorStandInPos(BlockPos pos) {
        this.mirrorStandInPos = pos;
    }

    public void markAsPortal() {
        this.isPortal = true;
        geometryChanged();
    }

    /**
     * The direction this observer's eye VISUALLY faces: its cardinal FACING (used by the mirror)
     * rotated by the SAME freeRot tilt the display uses. So detection lines up with the tilted model.
     */
    public Vec3d getObserverFacing() {
        BlockState s = getRepresentedState();
        org.joml.Vector3f eye = s.contains(Properties.FACING)
                ? new org.joml.Vector3f(s.get(Properties.FACING).getOffsetX(),
                                        s.get(Properties.FACING).getOffsetY(),
                                        s.get(Properties.FACING).getOffsetZ())
                : new org.joml.Vector3f(0f, 0f, -1f);
        org.joml.Quaternionf freeRot = new org.joml.Quaternionf()
                .rotateY((float) Math.toRadians(-this.placementYaw))
                .rotateX((float) Math.toRadians(this.placementPitch));
        freeRot.transform(eye);
        return new Vec3d(eye.x, eye.y, eye.z).normalize();
    }

    /** Fire the observer: power its mirror block for a couple ticks, emitting a redstone pulse. */
    public void fireObserverPulse(ServerWorld world) {
        if (this.shadowPos == null) return;
        BlockState s = world.getBlockState(this.shadowPos);
        if (s.contains(Properties.POWERED)) {
            world.setBlockState(this.shadowPos, s.with(Properties.POWERED, true), Block.NOTIFY_ALL);
            this.observerPulseTicks = 2;
        }
    }

    public boolean isPortal() {
        return this.isPortal;
    }

    public void setPlacementRotation(float yaw, float pitch) {
        this.placementYaw = yaw;
        this.placementPitch = pitch;
    }

    public UUID getSiblingUuid() { return this.siblingUuid; }
    public void setSiblingUuid(UUID uuid) { this.siblingUuid = uuid; }

    public BlockPos getLightPos() { return this.lightPos; }
    public void setLightPos(BlockPos pos) { this.lightPos = pos; }

    public float getPlacementYaw() { return this.placementYaw; }
    public float getPlacementPitch() { return this.placementPitch; }

    public void markAsPistonHead() {
        this.isPistonHead = true;
        this.extensionDir = 1; // immediately start extending
        this.extensionTick = 0;
    }

    public void startRetracting() {
        if (this.isPistonHead) {
            this.extensionDir = -1;
            this.extensionTick = 0;
        }
    }

    // --- Being solid ---

    /** Portals are walk-through; so are rails, redstone, torches and plants. */
    public boolean isSolid() {
        return !this.isPortal && !getCollisionTiltedShape().isEmpty();
    }

    /**
     * Always no: vanilla would collide with the upright box around the block. TiltedCollisions does the
     * real thing instead.
     */
    @Override
    public boolean isCollidable() {
        return false;
    }

    @Override
    public boolean canHit() {
        return !this.isRemoved();
    }

    @Override
    public boolean canBeHitByProjectile() {
        return !this.isRemoved();
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public void pushAwayFrom(Entity entity) {
        // never move
    }

    @Override
    public void move(MovementType movementType, Vec3d movement) {
        // never move
    }

    @Override
    public void tick() {
        super.tick();
        this.setVelocity(Vec3d.ZERO);

        if (this.getWorld().isClient) return;
        if (!(this.getWorld() instanceof ServerWorld serverWorld)) return;

        if (this.bedHalfNeedsTilt) tiltLikeOtherBedHalf(serverWorld);

        // Pull state changes from the shadow block every tick so cake bites, lever toggles,
        // door open/close, furnace lit-state, etc. propagate to the visible BlockDisplay.
        if (this.shadowPos != null) {
            // Manually drive the shadow BlockEntity's ticker so furnaces smelt, brewing stands
            // brew, hoppers move items, etc. — even if the chunk's ticking level somehow falls
            // below entity-ticking. If the chunk is also ticking naturally we double-tick;
            // furnaces just smelt faster, no correctness break.
            tickShadowBlockEntity(serverWorld);

            syncFromShadow(serverWorld);
            if (this.isRemoved()) return;
        }

        // Observer: end a manual output pulse after a couple ticks.
        if (this.observerPulseTicks > 0) {
            this.observerPulseTicks--;
            if (this.observerPulseTicks == 0 && this.shadowPos != null) {
                BlockState s = serverWorld.getBlockState(this.shadowPos);
                if (s.contains(Properties.POWERED)) {
                    serverWorld.setBlockState(this.shadowPos, s.with(Properties.POWERED, false), Block.NOTIFY_ALL);
                }
            }
        }

        // Portal: teleport any player standing in this block.
        if (this.isPortal) {
            for (PlayerEntity p : this.getWorld().getEntitiesByClass(PlayerEntity.class,
                    this.getBoundingBox().expand(0.1), p -> true)) {
                com.ToasterStudios.offgridblocks.portal.OffGridPortals.onPlayerInPortal(serverWorld, p);
            }
            return;
        }

        // Piston: animate or react to nearby redstone.
        if (this.isPistonHead) {
            tickPistonHead(serverWorld);
            if (this.isRemoved()) return;
        } else if (this.getRepresentedState().getBlock() instanceof PistonBlock) {
            tickPistonBody(serverWorld);
        }

        // Lazy cleanup: if our paired display went away (despawned, /kill, etc.) remove ourselves.
        if (this.displayUuid != null && this.age > 100 && this.age % 40 == 0) {
            Entity display = serverWorld.getEntity(this.displayUuid);
            if (display == null || display.isRemoved()) {
                this.discard();
            }
        }
    }

    // ===========================================================================
    // Piston logic
    // ===========================================================================

    /** Minecraft look vector from yaw/pitch — the placement look direction (the piston's push axis). */
    private static Vec3d lookVector(float yawDeg, float pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitch);
        return new Vec3d(-Math.sin(yaw) * cosPitch, -Math.sin(pitch), Math.cos(yaw) * cosPitch);
    }

    private void tickPistonBody(ServerWorld world) {
        // Forget a head that no longer exists (player broke it, etc.) so we can re-fire.
        if (this.pistonHeadUuid != null) {
            Entity h = world.getEntity(this.pistonHeadUuid);
            if (h == null || h.isRemoved()) this.pistonHeadUuid = null;
        }

        boolean powered = isPistonPowered(world);

        if (powered && this.pistonHeadUuid == null) {
            // Spawn the head with its FACE pointing along the same look vector as the body, so the
            // head emerges from the body's front and pushes that way. NORTH reference + faceAlong,
            // identical to how the body was oriented at placement.
            boolean sticky = this.getRepresentedState().isOf(Blocks.STICKY_PISTON);
            BlockState headState = Blocks.PISTON_HEAD.getDefaultState()
                    .with(Properties.FACING, Direction.NORTH)
                    .with(Properties.PISTON_TYPE,
                            sticky ? net.minecraft.block.enums.PistonType.STICKY
                                   : net.minecraft.block.enums.PistonType.DEFAULT);

            Vec3d look = lookVector(this.placementYaw, this.placementPitch);
            org.joml.Quaternionf headRot = OffGridPlacement.faceAlong(look);

            double cx = this.getX();
            double cy = this.getBlockCenter().y;
            double cz = this.getZ();
            OffGridBlockEntity head = OffGridPlacement.spawnHeadless(
                    world, headState, cx, cy, cz, headRot, this.placementYaw, this.placementPitch);
            if (head != null) {
                head.markAsPistonHead();
                head.pistonSticky = sticky;
                head.pistonBodyUuid = this.getUuid();
                this.pistonHeadUuid = head.getUuid();
                // Switch the body's VISUAL to the extended form (base only, no face plate) so it
                // doesn't look like there's a head stuck on the body while the real head is out.
                setBodyDisplayExtended(world, true);
            }
        } else if (!powered && this.pistonHeadUuid != null) {
            Entity head = world.getEntity(this.pistonHeadUuid);
            if (head instanceof OffGridBlockEntity h) {
                h.startRetracting();
            }
            this.pistonHeadUuid = null; // head will discard itself when retract finishes
            setBodyDisplayExtended(world, false); // restore the face plate
        }
    }

    /**
     * Set the body's BlockDisplay to the extended (true) or retracted (false) piston model.
     * Only the display blockstate changes — the represented state (and thus the full-block hitbox)
     * stays put, so collision is unaffected.
     */
    private void setBodyDisplayExtended(ServerWorld world, boolean extended) {
        if (this.displayUuid == null) return;
        if (!(world.getEntity(this.displayUuid) instanceof DisplayEntity.BlockDisplayEntity disp)) return;
        BlockState s = this.getRepresentedState();
        if (!s.contains(Properties.EXTENDED)) return;
        ((BlockDisplayEntityAccessor) disp).offgridblocks$setBlockState(s.with(Properties.EXTENDED, extended));
    }

    /**
     * The piston is powered if any off-grid redstone power-source block is touching it, OR if the
     * piston's block position is receiving redstone power from real world blocks. Covers both an
     * off-grid redstone block snapped onto the piston and a normal redstone setup nearby.
     */
    private boolean isPistonPowered(ServerWorld world) {
        Vec3d faceVec = lookVector(this.placementYaw, this.placementPitch).normalize();
        Direction faceDir = Direction.getFacing(faceVec.x, faceVec.y, faceVec.z);

        // 1. Off-grid power sources TOUCHING the piston — but not on the head side (a piston can't
        //    be powered through its own face, matching vanilla).
        Box search = this.getUprightBox().expand(0.35);
        Vec3d center = this.getBlockCenter();
        for (OffGridBlockEntity e : find(world, search, e -> e != this)) {
            if (!isRedstoneSource(e.getRepresentedState())) continue;
            Vec3d dir = e.getBlockCenter().subtract(center);
            if (dir.lengthSquared() > 1.0e-6 && dir.normalize().dotProduct(faceVec) > 0.5) {
                continue; // source is on the head side — ignore
            }
            return true;
        }

        // 2. Redstone wire / components leading into the piston's mirror sensor, from any side
        //    except the head side. Mirrors vanilla isReceivingRedstonePower minus the front face.
        if (this.pistonSensorPos != null) {
            for (Direction d : Direction.values()) {
                if (d == faceDir) continue; // can't be powered from the head side
                BlockPos neighbor = this.pistonSensorPos.offset(d);
                if (world.getEmittedRedstonePower(neighbor, d) > 0) return true;
            }
        }
        return false;
    }

    private static boolean isRedstoneSource(BlockState s) {
        // Always-on sources.
        if (s.isOf(Blocks.REDSTONE_BLOCK) || s.isOf(Blocks.REDSTONE_TORCH) || s.isOf(Blocks.REDSTONE_WALL_TORCH)) {
            return true;
        }
        // Powered switches (lever, button, pressure plate) — their POWERED state is synced from the
        // mirror, so flipping an off-grid lever next to a piston powers it.
        if (s.contains(Properties.POWERED) && s.get(Properties.POWERED)) return true;
        // Energised redstone dust touching the piston.
        if (s.contains(Properties.POWER) && s.get(Properties.POWER) > 0) return true;
        return false;
    }

    /** Push axis = the placement look vector (any angle), normalized. */
    private Vec3d pushDirection() {
        return lookVector(this.placementYaw, this.placementPitch).normalize();
    }

    private void tickPistonHead(ServerWorld world) {
        // If the owning body is gone (broken, unloaded), remove this orphaned head.
        if (this.pistonBodyUuid != null) {
            Entity body = world.getEntity(this.pistonBodyUuid);
            if (body == null || body.isRemoved()) {
                this.discardWithDisplay();
                return;
            }
        }

        if (this.extensionDir == 0) return;
        Vec3d forward = pushDirection();

        // On the first extension tick, collect the line of off-grid blocks in front to push.
        if (this.extensionDir > 0 && !this.pushedCollected) {
            collectPushedBlocks(world, forward);
            this.pushedCollected = true;
        }
        // On the first retraction tick, a sticky head grabs the single block in front to pull back.
        if (this.extensionDir < 0 && this.pistonSticky && !this.pulledCollected) {
            collectPulledBlock(world, forward);
            this.pulledCollected = true;
        }

        if (this.extensionTick >= PISTON_ANIM_TICKS) {
            if (this.extensionDir < 0) {
                this.discardWithDisplay(); // fully retracted; remove the head
            } else {
                this.extensionDir = 0; // fully extended; rest
            }
            return;
        }

        double dx = forward.x * PISTON_STEP * this.extensionDir;
        double dy = forward.y * PISTON_STEP * this.extensionDir;
        double dz = forward.z * PISTON_STEP * this.extensionDir;

        moveSelfAndDisplay(world, dx, dy, dz);

        if (this.extensionDir > 0) {
            // Extending: carry the pushed line forward with the head.
            for (UUID uuid : this.pushedUuids) {
                if (world.getEntity(uuid) instanceof OffGridBlockEntity pushed) {
                    pushed.moveSelfAndDisplay(world, dx, dy, dz);
                }
            }
        } else {
            // Retracting (sticky): drag the grabbed blocks back with the head.
            for (UUID uuid : this.pulledUuids) {
                if (world.getEntity(uuid) instanceof OffGridBlockEntity pulled) {
                    pulled.moveSelfAndDisplay(world, dx, dy, dz);
                }
            }
        }

        this.extensionTick++;
    }

    /** Move this entity's hitbox AND its paired BlockDisplay by the given delta. */
    private void moveSelfAndDisplay(ServerWorld world, double dx, double dy, double dz) {
        this.setPosition(this.getX() + dx, this.getY() + dy, this.getZ() + dz);
        if (this.displayUuid != null) {
            Entity display = world.getEntity(this.displayUuid);
            if (display != null) {
                display.setPosition(display.getX() + dx, display.getY() + dy, display.getZ() + dz);
            }
        }
    }

    /**
     * Walk forward from the head one block at a time, collecting off-grid blocks to push.
     * Stops at the first gap, at the push limit, or cancels the whole push if it hits an
     * immovable block (obsidian, another piston head, etc.).
     */
    private void collectPushedBlocks(ServerWorld world, Vec3d forward) {
        this.pushedUuids.clear();
        java.util.List<UUID> r = collectMovable(world, forward, false);
        if (r != null) this.pushedUuids.addAll(r);
    }

    /** Sticky retraction: grab the block one step ahead (plus anything stuck to it via slime/honey). */
    private void collectPulledBlock(ServerWorld world, Vec3d forward) {
        this.pulledUuids.clear();
        java.util.List<UUID> r = collectMovable(world, forward, true);
        if (r != null) this.pulledUuids.addAll(r);
    }

    /**
     * Gather the off-grid blocks a piston moves. For push: the straight line ahead (an immovable
     * block cancels). For pull: the single block one step ahead. Then both grow by SLIME/HONEY
     * adhesion — a slime/honey block drags every adjacent movable off-grid block, recursively.
     */
    private java.util.List<UUID> collectMovable(ServerWorld world, Vec3d forward, boolean isPull) {
        java.util.LinkedHashSet<UUID> set = new java.util.LinkedHashSet<>();
        java.util.ArrayDeque<OffGridBlockEntity> queue = new java.util.ArrayDeque<>();
        Vec3d center = this.getBlockCenter();

        if (isPull) {
            OffGridBlockEntity f = findOffGridAt(world, center.add(forward));
            if (f != null && isMovable(f)) { set.add(f.getUuid()); queue.add(f); }
        } else {
            Vec3d probe = center;
            for (int i = 1; i <= PISTON_PUSH_LIMIT; i++) {
                probe = probe.add(forward);
                OffGridBlockEntity f = findOffGridAt(world, probe);
                if (f == null) break;                 // gap — nothing more in the line
                if (!isMovable(f)) return null;        // immovable cancels the whole push
                if (set.add(f.getUuid())) queue.add(f);
            }
        }

        // Slime / honey adhesion: drag adjacent movable blocks along.
        while (!queue.isEmpty()) {
            OffGridBlockEntity b = queue.poll();
            if (!isSticky(b.getRepresentedState())) continue;
            Vec3d bc = b.getBlockCenter();
            for (Direction d : Direction.values()) {
                if (set.size() >= PISTON_PUSH_LIMIT) break;
                OffGridBlockEntity n = findOffGridAt(world, bc.add(Vec3d.of(d.getVector())));
                if (n == null || n == this || !isMovable(n)) continue;
                if (set.add(n.getUuid())) queue.add(n);
            }
        }
        return new java.util.ArrayList<>(set);
    }

    private static boolean isMovable(OffGridBlockEntity e) {
        BlockState s = e.getRepresentedState();
        // PistonBlock.isMovable names these four itself; their own piston behaviour says "normal".
        if (s.isOf(Blocks.OBSIDIAN) || s.isOf(Blocks.CRYING_OBSIDIAN) || s.isOf(Blocks.RESPAWN_ANCHOR)
                || s.isOf(Blocks.REINFORCED_DEEPSLATE)) return false;
        return s.getPistonBehavior() != net.minecraft.block.piston.PistonBehavior.BLOCK && !e.isPistonHead;
    }

    private static boolean isSticky(BlockState s) {
        return s.isOf(Blocks.SLIME_BLOCK) || s.isOf(Blocks.HONEY_BLOCK);
    }

    /** Nearest non-piston-head off-grid block near {@code point}, else null. */
    private OffGridBlockEntity findOffGridAt(ServerWorld world, Vec3d point) {
        double r = 0.3;
        Box probeBox = new Box(point.x - r, point.y - r, point.z - r,
                point.x + r, point.y + r, point.z + r);
        OffGridBlockEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (OffGridBlockEntity e : find(world, probeBox,
                e -> e != this && !e.isPistonHead && e != null)) {
            double d = e.getBlockCenter().squaredDistanceTo(point);
            if (d < bestDist) { bestDist = d; best = e; }
        }
        return best;
    }

    @SuppressWarnings("unchecked")
    private void tickShadowBlockEntity(ServerWorld world) {
        BlockState shadowState = world.getBlockState(this.shadowPos);
        if (!(shadowState.getBlock() instanceof BlockEntityProvider provider)) return;
        BlockEntity be = world.getBlockEntity(this.shadowPos);
        if (be == null) return;
        BlockEntityType<BlockEntity> beType = (BlockEntityType<BlockEntity>) be.getType();
        BlockEntityTicker<BlockEntity> ticker = provider.getTicker(world, shadowState, beType);
        if (ticker != null) {
            ticker.tick(world, this.shadowPos, shadowState, be);
        }
    }

    private int shadowAirTickCount = 0;

    private void syncFromShadow(ServerWorld world) {
        BlockState shadowState = world.getBlockState(this.shadowPos);
        BlockState currentState = this.getRepresentedState();

        // Shadow block reads as air. Don't immediately discard — the shadow chunk could just be
        // mid-load. Only treat the block as truly gone after a few consecutive air observations.
        if (shadowState.isAir()) {
            this.shadowAirTickCount++;
            if (this.shadowAirTickCount >= 5 && !currentState.isAir()) {
                this.shadowPos = null;
                this.discardWithDisplay();
            }
            return;
        }
        this.shadowAirTickCount = 0;

        // State changed (lever toggled, cake bitten, furnace lit, door opened): mirror it onto our
        // entity AND the paired BlockDisplay so the visual reflects the new state.
        if (shadowState != currentState) {
            this.setRepresentedState(shadowState);
            if (this.displayUuid != null) {
                Entity display = world.getEntity(this.displayUuid);
                if (display instanceof DisplayEntity.BlockDisplayEntity blockDisplay) {
                    ((BlockDisplayEntityAccessor) blockDisplay).offgridblocks$setBlockState(shadowState);
                }
            }
            if (shadowState.getBlock() instanceof DoorBlock) openOtherHalf(world, shadowState);
        }
    }

    /** The two halves' hidden blocks aren't next to each other, so vanilla can't swing them together. */
    private void openOtherHalf(ServerWorld world, BlockState door) {
        if (this.siblingUuid == null || !(world.getEntity(this.siblingUuid) instanceof OffGridBlockEntity other)
                || other.shadowPos == null) return;
        BlockState half = world.getBlockState(other.shadowPos);
        if (half.isOf(door.getBlock()) && half.get(DoorBlock.OPEN) != door.get(DoorBlock.OPEN)) {
            world.setBlockState(other.shadowPos, half.with(DoorBlock.OPEN, door.get(DoorBlock.OPEN)), Block.NOTIFY_LISTENERS);
            other.syncFromShadow(world);
        }
    }

    /** One display draws a whole bed, so its far half is only a hitbox and saved no angle of its own. */
    private void tiltLikeOtherBedHalf(ServerWorld world) {
        if (this.siblingUuid == null) {
            this.bedHalfNeedsTilt = false;
        } else if (world.getEntity(this.siblingUuid) instanceof OffGridBlockEntity other) {
            this.bedHalfNeedsTilt = false;
            setPlacementRotation(other.placementYaw, other.placementPitch);
            setRepresentedState(getRepresentedState().with(BedBlock.PART, BedPart.HEAD));
            Box model = BlockShapes.bounds(getRepresentedState());
            setTilt(other.getBlockRotation(), model.getCenter(), model.getLengthY());
        }
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        if (this.isRemoved() || this.getWorld().isClient) return false;
        Entity attacker = source.getAttacker();
        if (!(attacker instanceof PlayerEntity player)) return false;
        if (this.isInvulnerableTo(source)) return false;

        if (!player.getAbilities().creativeMode) {
            Block block = this.getRepresentedState().getBlock();
            ItemStack drop = new ItemStack(block);
            this.dropStack(drop);
        }

        // Also discard the paired half (other door half, other bed half, etc.) so we don't
        // leave an orphan visual, AND so the sibling's damage handler can't be triggered
        // afterward to drop a duplicate item.
        if (this.siblingUuid != null && this.getWorld() instanceof ServerWorld serverWorld) {
            Entity sibling = serverWorld.getEntity(this.siblingUuid);
            if (sibling instanceof OffGridBlockEntity sib) {
                sib.siblingUuid = null; // break the link before discarding to avoid loops
                sib.discardWithDisplay();
            }
        }

        // Breaking a piece of an obsidian portal frame extinguishes the connected portal.
        if (this.getRepresentedState().isOf(Blocks.OBSIDIAN) && this.getWorld() instanceof ServerWorld sw) {
            com.ToasterStudios.offgridblocks.portal.OffGridPortals.onObsidianBroken(
                    sw, BlockPos.ofFloored(this.getBlockCenter()));
        }

        // Fire any observer that faces this block (it's about to be removed).
        if (this.getWorld() instanceof ServerWorld ow) {
            com.ToasterStudios.offgridblocks.observer.OffGridObservers.notifyChange(
                    ow, BlockPos.ofFloored(this.getBlockCenter()));
        }

        this.discardWithDisplay();
        return true;
    }

    public void discardWithDisplay() {
        if (!this.getWorld().isClient && this.getWorld() instanceof ServerWorld serverWorld) {
            // 1. Harvest the shadow BlockEntity's inventory and drop the items at this entity's
            //    visible position (so the player can pick them up where the chest was, not in the void).
            if (this.shadowPos != null) {
                BlockEntity shadowBe = serverWorld.getBlockEntity(this.shadowPos);
                if (shadowBe instanceof Inventory inv) {
                    for (int i = 0; i < inv.size(); i++) {
                        ItemStack stack = inv.getStack(i);
                        if (!stack.isEmpty()) {
                            ItemEntity drop = new ItemEntity(serverWorld,
                                    this.getX(), this.getY() + 0.5, this.getZ(), stack.copy());
                            serverWorld.spawnEntity(drop);
                        }
                        inv.setStack(i, ItemStack.EMPTY);
                    }
                }
                ShadowBlockArea.free(serverWorld, this.shadowPos);
                this.shadowPos = null;
            }
            // 2. Remove the invisible light block, if we placed one.
            if (this.lightPos != null) {
                com.ToasterStudios.offgridblocks.placement.OffGridLight.remove(serverWorld, this.lightPos);
                this.lightPos = null;
            }
            // 3. If this is a piston body with an extended head, remove the head too.
            if (this.pistonHeadUuid != null) {
                Entity head = serverWorld.getEntity(this.pistonHeadUuid);
                if (head instanceof OffGridBlockEntity h) h.discardWithDisplay();
                this.pistonHeadUuid = null;
            }
            // 3b. Remove the piston's redstone-mirror sensor block.
            if (this.pistonSensorPos != null) {
                ShadowBlockArea.free(serverWorld, this.pistonSensorPos);
                this.pistonSensorPos = null;
            }
            // 3c. Remove the observer stand-in (NOTIFY_ALL inside free() makes adjacent observers fire).
            if (this.mirrorStandInPos != null) {
                ShadowBlockArea.free(serverWorld, this.mirrorStandInPos);
                this.mirrorStandInPos = null;
            }
            // 4. Remove the paired BlockDisplay.
            if (this.displayUuid != null) {
                Entity display = serverWorld.getEntity(this.displayUuid);
                if (display != null) display.discard();
            }
        }
        this.discard();
    }

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
        if (nbt.contains("DisplayBlockState")) {
            RegistryEntryLookup<Block> lookup =
                    this.getWorld().createCommandRegistryWrapper(RegistryKeys.BLOCK);
            BlockState state = NbtHelper.toBlockState(lookup, nbt.getCompound("DisplayBlockState"));
            this.setRepresentedState(state);
        }
        if (nbt.containsUuid("DisplayUuid")) {
            this.displayUuid = nbt.getUuid("DisplayUuid");
        }
        if (nbt.contains("ShadowPos")) {
            Optional<BlockPos> parsed = NbtHelper.toBlockPos(nbt, "ShadowPos");
            parsed.ifPresent(p -> this.shadowPos = p);
        }
        if (nbt.contains("PlacementYaw")) this.placementYaw = nbt.getFloat("PlacementYaw");
        if (nbt.contains("PlacementPitch")) this.placementPitch = nbt.getFloat("PlacementPitch");
        if (nbt.containsUuid("PistonHeadUuid")) this.pistonHeadUuid = nbt.getUuid("PistonHeadUuid");
        if (nbt.containsUuid("PistonBodyUuid")) this.pistonBodyUuid = nbt.getUuid("PistonBodyUuid");
        if (nbt.contains("PistonSensorPos")) {
            NbtHelper.toBlockPos(nbt, "PistonSensorPos").ifPresent(p -> this.pistonSensorPos = p);
        }
        if (nbt.contains("MirrorStandInPos")) {
            NbtHelper.toBlockPos(nbt, "MirrorStandInPos").ifPresent(p -> this.mirrorStandInPos = p);
        }
        this.isPortal = nbt.getBoolean("IsPortal");
        this.isPistonHead = nbt.getBoolean("IsPistonHead");
        this.pistonSticky = nbt.getBoolean("PistonSticky");
        this.extensionTick = nbt.getInt("ExtensionTick");
        this.extensionDir = nbt.getInt("ExtensionDir");
        if (nbt.containsUuid("SiblingUuid")) this.siblingUuid = nbt.getUuid("SiblingUuid");
        if (nbt.contains("LightPos")) {
            NbtHelper.toBlockPos(nbt, "LightPos").ifPresent(p -> this.lightPos = p);
        }

        NbtList tilt = nbt.getList("BlockTilt", NbtElement.FLOAT_TYPE);
        if (tilt.size() == 7) {
            this.dataTracker.set(BLOCK_ROTATION, new Quaternionf(tilt.getFloat(0), tilt.getFloat(1), tilt.getFloat(2), tilt.getFloat(3)));
            this.dataTracker.set(BLOCK_ORIGIN, new Vector3f(tilt.getFloat(4), tilt.getFloat(5), tilt.getFloat(6)));
            geometryChanged();
        } else {
            // Saved by a version that only had upright hitboxes: work the angle out from how it was placed.
            Quaternionf rotation = this.isPortal ? new Quaternionf()
                    : this.isPistonHead || getRepresentedState().getBlock() instanceof PistonBlock
                    ? OffGridPlacement.faceAlong(lookVector(this.placementYaw, this.placementPitch))
                    : OffGridPlacement.lookRotation(this.placementYaw, this.placementPitch);
            Box model = BlockShapes.boundsBeforeTilt(getRepresentedState());
            setTilt(rotation, model.getCenter(), model.getLengthY());
            this.bedHalfNeedsTilt = this.displayUuid == null && getRepresentedState().getBlock() instanceof BedBlock;
        }
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        nbt.put("DisplayBlockState", NbtHelper.fromBlockState(this.getRepresentedState()));
        if (this.displayUuid != null) {
            nbt.putUuid("DisplayUuid", this.displayUuid);
        }
        if (this.shadowPos != null) {
            nbt.put("ShadowPos", NbtHelper.fromBlockPos(this.shadowPos));
        }
        nbt.putFloat("PlacementYaw", this.placementYaw);
        nbt.putFloat("PlacementPitch", this.placementPitch);
        if (this.pistonHeadUuid != null) nbt.putUuid("PistonHeadUuid", this.pistonHeadUuid);
        if (this.pistonBodyUuid != null) nbt.putUuid("PistonBodyUuid", this.pistonBodyUuid);
        if (this.pistonSensorPos != null) nbt.put("PistonSensorPos", NbtHelper.fromBlockPos(this.pistonSensorPos));
        if (this.mirrorStandInPos != null) nbt.put("MirrorStandInPos", NbtHelper.fromBlockPos(this.mirrorStandInPos));
        if (this.isPortal) nbt.putBoolean("IsPortal", true);
        if (this.isPistonHead) nbt.putBoolean("IsPistonHead", true);
        if (this.pistonSticky) nbt.putBoolean("PistonSticky", true);
        if (this.extensionTick != 0) nbt.putInt("ExtensionTick", this.extensionTick);
        if (this.extensionDir != 0) nbt.putInt("ExtensionDir", this.extensionDir);
        if (this.siblingUuid != null) nbt.putUuid("SiblingUuid", this.siblingUuid);
        if (this.lightPos != null) nbt.put("LightPos", NbtHelper.fromBlockPos(this.lightPos));
        if (this.bedHalfNeedsTilt) return; // not known yet
        Quaternionf q = getBlockRotation();
        Vector3f o = getBlockOrigin();
        NbtList tilt = new NbtList();
        for (float f : new float[]{q.x(), q.y(), q.z(), q.w(), o.x(), o.y(), o.z()}) tilt.add(NbtFloat.of(f));
        nbt.put("BlockTilt", tilt);
    }
}
