package com.ToasterStudios.offgridblocks.entity;

import com.ToasterStudios.offgridblocks.collision.BlockShapes;
import com.ToasterStudios.offgridblocks.collision.Contact;
import com.ToasterStudios.offgridblocks.collision.TiltedShape;
import com.ToasterStudios.offgridblocks.mixin.BlockDisplayAccessor;
import com.ToasterStudios.offgridblocks.observer.OffGridObservers;
import com.ToasterStudios.offgridblocks.placement.OffGridLight;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import com.ToasterStudios.offgridblocks.placement.ShadowBlockArea;
import com.ToasterStudios.offgridblocks.portal.OffGridPortals;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.List;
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

    private static final EntityDataAccessor<BlockState> BLOCK_STATE =
            SynchedEntityData.defineId(OffGridBlockEntity.class, EntityDataSerializers.BLOCK_STATE);
    private static final EntityDataAccessor<Quaternionfc> BLOCK_ROTATION =
            SynchedEntityData.defineId(OffGridBlockEntity.class, EntityDataSerializers.QUATERNION);
    private static final EntityDataAccessor<Vector3fc> BLOCK_ORIGIN =
            SynchedEntityData.defineId(OffGridBlockEntity.class, EntityDataSerializers.VECTOR3);

    /** Everything worked out from the block and its rotation. Rebuilt only when one of those changes. */
    private record Geometry(VoxelShape outline, TiltedShape tiltedOutline, TiltedShape tiltedCollision,
                            Vec3 center, Vec3 size) {}

    private @Nullable Geometry geometry;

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

    // Piston body fields (only meaningful when representedState is a PistonBaseBlock).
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
    private final List<UUID> pushedUuids = new java.util.ArrayList<>();
    private boolean pushedCollected = false;
    /** Sticky pistons pull these blocks back on retraction (slime/honey drag extras). */
    private final List<UUID> pulledUuids = new java.util.ArrayList<>();
    private boolean pulledCollected = false;
    private boolean pistonSticky = false;

    public OffGridBlockEntity(EntityType<? extends OffGridBlockEntity> type, Level level) {
        super(type, level);
        this.setNoGravity(true);
        this.blocksBuilding = true;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(BLOCK_STATE, Blocks.STONE.defaultBlockState());
        builder.define(BLOCK_ROTATION, new Quaternionf());
        builder.define(BLOCK_ORIGIN, new Vector3f(-0.5f, 0f, -0.5f));
    }

    public BlockState getRepresentedState() {
        return this.entityData.get(BLOCK_STATE);
    }

    public void setRepresentedState(BlockState state) {
        this.entityData.set(BLOCK_STATE, state);
        geometryChanged();
    }

    // --- Shape: follows the block's own shape at the angle it's drawn at ---

    /**
     * Turn the block about {@code pivot}, a point in the block's own 0..1 space (the middle of its shape).
     * That point ends up {@code height / 2} above this entity, which is where older versions of the mod
     * put it too, so blocks saved by them stay in place.
     */
    public void setTilt(Quaternionfc rotation, Vec3 pivot, double height) {
        Vector3f turned = rotation.transform(new Vector3f((float) pivot.x, (float) pivot.y, (float) pivot.z));
        this.entityData.set(BLOCK_ROTATION, new Quaternionf(rotation));
        this.entityData.set(BLOCK_ORIGIN, new Vector3f(0f, (float) (height * 0.5), 0f).sub(turned));
        geometryChanged();
    }

    public Quaternionfc getBlockRotation() {
        return this.entityData.get(BLOCK_ROTATION);
    }

    public Vector3fc getBlockOrigin() {
        return this.entityData.get(BLOCK_ORIGIN);
    }

    private void geometryChanged() {
        this.geometry = null;
        this.setBoundingBox(this.makeBoundingBox());
    }

    private Geometry geometry() {
        if (this.geometry == null) {
            BlockState state = getRepresentedState();
            Quaterniond rotation = new Quaterniond(getBlockRotation()).normalize();
            Vector3fc o = getBlockOrigin();
            VoxelShape outline = BlockShapes.outline(state);
            AABB b = outline.bounds();
            Vector3d c = rotation.transform(new Vector3d(b.getCenter().x, b.getCenter().y, b.getCenter().z));
            this.geometry = new Geometry(outline,
                    TiltedShape.of(BlockShapes.boxes(outline), rotation, o.x(), o.y(), o.z()),
                    TiltedShape.of(BlockShapes.collision(state), rotation, o.x(), o.y(), o.z()),
                    new Vec3(c.x + o.x(), c.y + o.y(), c.z + o.z()),
                    new Vec3(b.getXsize(), b.getYsize(), b.getZsize()));
        }
        return this.geometry;
    }

    @Override
    protected AABB makeBoundingBox(Vec3 at) {
        if (this.entityData == null) return super.makeBoundingBox(at); // still inside Entity's constructor
        TiltedShape s = geometry().tiltedOutline;
        return new AABB(at.x + s.minX, at.y + s.minY, at.z + s.minZ, at.x + s.maxX, at.y + s.maxY, at.z + s.maxZ);
    }

    /** Relative to {@link #position()}. */
    public TiltedShape getCollisionTiltedShape() {
        return geometry().tiltedCollision;
    }

    /** Relative to {@link #position()}. */
    public TiltedShape getOutlineTiltedShape() {
        return geometry().tiltedOutline;
    }

    /** The untilted outline, for drawing with the block's rotation applied. */
    public VoxelShape getOutlineVoxelShape() {
        return geometry().outline;
    }

    /** The middle of the block as drawn. */
    public Vec3 getBlockCenter() {
        return this.position().add(geometry().center);
    }

    /** The box this block would fill if it weren't tilted. Redstone, pistons and portals reason in these. */
    public AABB getUprightBox() {
        Vec3 size = geometry().size;
        return AABB.ofSize(getBlockCenter(), size.x, size.y, size.z);
    }

    /** Off-grid blocks whose untilted box touches {@code area}. */
    public static List<OffGridBlockEntity> find(Level level, AABB area, Predicate<OffGridBlockEntity> filter) {
        return level.getEntitiesOfClass(OffGridBlockEntity.class, area.inflate(1.0),
                e -> filter.test(e) && e.getUprightBox().intersects(area));
    }

    /** Where a line first touches this block's real surface, or null. */
    public @Nullable Contact raycast(Vec3 from, Vec3 to) {
        Contact hit = new Contact();
        getOutlineTiltedShape().raycast(from.x - getX(), from.y - getY(), from.z - getZ(),
                to.x - from.x, to.y - from.y, to.z - from.z, hit);
        return hit.hit ? hit : null;
    }

    /** Which way the surface faces at a point on it. */
    public Vec3 surfaceNormal(Vec3 point) {
        double[] n = geometry().tiltedOutline.normalAt(point.x - getX(), point.y - getY(), point.z - getZ());
        return new Vec3(n[0], n[1], n[2]);
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> data) {
        super.onSyncedDataUpdated(data);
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
    public Vec3 getObserverFacing() {
        BlockState s = getRepresentedState();
        Vector3f eye = s.hasProperty(BlockStateProperties.FACING)
                ? new Vector3f(s.getValue(BlockStateProperties.FACING).getStepX(),
                                        s.getValue(BlockStateProperties.FACING).getStepY(),
                                        s.getValue(BlockStateProperties.FACING).getStepZ())
                : new Vector3f(0f, 0f, -1f);
        Quaternionf freeRot = new Quaternionf()
                .rotateY((float) Math.toRadians(-this.placementYaw))
                .rotateX((float) Math.toRadians(this.placementPitch));
        freeRot.transform(eye);
        return new Vec3(eye.x, eye.y, eye.z).normalize();
    }

    /** Fire the observer: power its mirror block for a couple ticks, emitting a redstone pulse. */
    public void fireObserverPulse(ServerLevel world) {
        if (this.shadowPos == null) return;
        BlockState s = world.getBlockState(this.shadowPos);
        if (s.hasProperty(BlockStateProperties.POWERED)) {
            world.setBlock(this.shadowPos, s.setValue(BlockStateProperties.POWERED, true), Block.UPDATE_ALL);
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
    public boolean canBeCollidedWith(@Nullable Entity other) {
        return false;
    }

    @Override
    public boolean isPickable() {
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
    public void push(Entity entity) {
        // never move
    }

    @Override
    public void push(double x, double y, double z) {
        // never move
    }

    @Override
    public void move(MoverType type, Vec3 movement) {
        // never move
    }

    @Override
    public ItemStack getPickResult() {
        return new ItemStack(getRepresentedState().getBlock());
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        return OffGridInteractions.use(this, player, hand, this.position().add(location));
    }

    @Override
    public void tick() {
        super.tick();
        this.setDeltaMovement(Vec3.ZERO);

        if (!(this.level() instanceof ServerLevel serverLevel)) return;

        // Pull state changes from the shadow block every tick so cake bites, lever toggles,
        // door open/close, furnace lit-state, etc. propagate to the visible BlockDisplay.
        if (this.shadowPos != null) {
            // Manually drive the shadow BlockEntity's ticker so furnaces smelt, brewing stands
            // brew, hoppers move items, etc. — even if the chunk's ticking level somehow falls
            // below entity-ticking. If the chunk is also ticking naturally we double-tick;
            // furnaces just smelt faster, no correctness break.
            tickShadowBlockEntity(serverLevel);

            syncFromShadow(serverLevel);
            if (this.isRemoved()) return;
        }

        // Observer: end a manual output pulse after a couple ticks.
        if (this.observerPulseTicks > 0) {
            this.observerPulseTicks--;
            if (this.observerPulseTicks == 0 && this.shadowPos != null) {
                BlockState s = serverLevel.getBlockState(this.shadowPos);
                if (s.hasProperty(BlockStateProperties.POWERED)) {
                    serverLevel.setBlock(this.shadowPos, s.setValue(BlockStateProperties.POWERED, false), Block.UPDATE_ALL);
                }
            }
        }

        // Portal: teleport any player standing in this block.
        if (this.isPortal) {
            for (Player p : serverLevel.getEntitiesOfClass(Player.class, this.getBoundingBox().inflate(0.1))) {
                OffGridPortals.onPlayerInPortal(serverLevel, p);
            }
            return;
        }

        // Piston: animate or react to nearby redstone.
        if (this.isPistonHead) {
            tickPistonHead(serverLevel);
            if (this.isRemoved()) return;
        } else if (this.getRepresentedState().getBlock() instanceof PistonBaseBlock) {
            tickPistonBody(serverLevel);
        }

        // Lazy cleanup: if our paired display went away (despawned, /kill, etc.) remove ourselves.
        if (this.displayUuid != null && this.tickCount > 100 && this.tickCount % 40 == 0) {
            Entity display = serverLevel.getEntity(this.displayUuid);
            if (display == null || display.isRemoved()) {
                this.discard();
            }
        }
    }

    // ===========================================================================
    // Piston logic
    // ===========================================================================

    /** Minecraft look vector from yaw/pitch — the placement look direction (the piston's push axis). */
    private static Vec3 lookVector(float yawDeg, float pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * cosPitch, -Math.sin(pitch), Math.cos(yaw) * cosPitch);
    }

    private void tickPistonBody(ServerLevel world) {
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
            boolean sticky = this.getRepresentedState().is(Blocks.STICKY_PISTON);
            BlockState headState = Blocks.PISTON_HEAD.defaultBlockState()
                    .setValue(BlockStateProperties.FACING, Direction.NORTH)
                    .setValue(BlockStateProperties.PISTON_TYPE,
                            sticky ? PistonType.STICKY
                                   : PistonType.DEFAULT);

            Vec3 look = lookVector(this.placementYaw, this.placementPitch);
            Quaternionf headRot = OffGridPlacement.faceAlong(look);

            double cx = this.getX();
            double cy = this.getBlockCenter().y;
            double cz = this.getZ();
            OffGridBlockEntity head = OffGridPlacement.spawnHeadless(
                    world, headState, cx, cy, cz, headRot, this.placementYaw, this.placementPitch);
            if (head != null) {
                head.markAsPistonHead();
                head.pistonSticky = sticky;
                head.pistonBodyUuid = this.getUUID();
                this.pistonHeadUuid = head.getUUID();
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
    private void setBodyDisplayExtended(ServerLevel world, boolean extended) {
        if (this.displayUuid == null) return;
        if (!(world.getEntity(this.displayUuid) instanceof Display.BlockDisplay disp)) return;
        BlockState s = this.getRepresentedState();
        if (!s.hasProperty(BlockStateProperties.EXTENDED)) return;
        ((BlockDisplayAccessor) disp).offgridblocks$setBlockState(s.setValue(BlockStateProperties.EXTENDED, extended));
    }

    /**
     * The piston is powered if any off-grid redstone power-source block is touching it, OR if the
     * piston's block position is receiving redstone power from real world blocks. Covers both an
     * off-grid redstone block snapped onto the piston and a normal redstone setup nearby.
     */
    private boolean isPistonPowered(ServerLevel world) {
        Vec3 faceVec = lookVector(this.placementYaw, this.placementPitch).normalize();
        Direction faceDir = Direction.getApproximateNearest(faceVec);

        // 1. Off-grid power sources TOUCHING the piston — but not on the head side (a piston can't
        //    be powered through its own face, matching vanilla).
        AABB search = this.getUprightBox().inflate(0.35);
        Vec3 center = this.getBlockCenter();
        for (OffGridBlockEntity e : find(world, search, e -> e != this)) {
            if (!isRedstoneSource(e.getRepresentedState())) continue;
            Vec3 dir = e.getBlockCenter().subtract(center);
            if (dir.lengthSqr() > 1.0e-6 && dir.normalize().dot(faceVec) > 0.5) {
                continue; // source is on the head side — ignore
            }
            return true;
        }

        // 2. Redstone wire / components leading into the piston's mirror sensor, from any side
        //    except the head side. Mirrors vanilla isReceivingRedstonePower minus the front face.
        if (this.pistonSensorPos != null) {
            for (Direction d : Direction.values()) {
                if (d == faceDir) continue; // can't be powered from the head side
                BlockPos neighbor = this.pistonSensorPos.relative(d);
                if (world.getSignal(neighbor, d) > 0) return true;
            }
        }
        return false;
    }

    private static boolean isRedstoneSource(BlockState s) {
        // Always-on sources.
        if (s.is(Blocks.REDSTONE_BLOCK) || s.is(Blocks.REDSTONE_TORCH) || s.is(Blocks.REDSTONE_WALL_TORCH)) {
            return true;
        }
        // Powered switches (lever, button, pressure plate) — their POWERED state is synced from the
        // mirror, so flipping an off-grid lever next to a piston powers it.
        if (s.hasProperty(BlockStateProperties.POWERED) && s.getValue(BlockStateProperties.POWERED)) return true;
        // Energised redstone dust touching the piston.
        if (s.hasProperty(BlockStateProperties.POWER) && s.getValue(BlockStateProperties.POWER) > 0) return true;
        return false;
    }

    /** Push axis = the placement look vector (any angle), normalized. */
    private Vec3 pushDirection() {
        return lookVector(this.placementYaw, this.placementPitch).normalize();
    }

    private void tickPistonHead(ServerLevel world) {
        // If the owning body is gone (broken, unloaded), remove this orphaned head.
        if (this.pistonBodyUuid != null) {
            Entity body = world.getEntity(this.pistonBodyUuid);
            if (body == null || body.isRemoved()) {
                this.discardWithDisplay();
                return;
            }
        }

        if (this.extensionDir == 0) return;
        Vec3 forward = pushDirection();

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
    private void moveSelfAndDisplay(ServerLevel world, double dx, double dy, double dz) {
        this.setPos(this.getX() + dx, this.getY() + dy, this.getZ() + dz);
        if (this.displayUuid != null) {
            Entity display = world.getEntity(this.displayUuid);
            if (display != null) {
                display.setPos(display.getX() + dx, display.getY() + dy, display.getZ() + dz);
            }
        }
    }

    /**
     * Walk forward from the head one block at a time, collecting off-grid blocks to push.
     * Stops at the first gap, at the push limit, or cancels the whole push if it hits an
     * immovable block (obsidian, another piston head, etc.).
     */
    private void collectPushedBlocks(ServerLevel world, Vec3 forward) {
        this.pushedUuids.clear();
        List<UUID> r = collectMovable(world, forward, false);
        if (r != null) this.pushedUuids.addAll(r);
    }

    /** Sticky retraction: grab the block one step ahead (plus anything stuck to it via slime/honey). */
    private void collectPulledBlock(ServerLevel world, Vec3 forward) {
        this.pulledUuids.clear();
        List<UUID> r = collectMovable(world, forward, true);
        if (r != null) this.pulledUuids.addAll(r);
    }

    /**
     * Gather the off-grid blocks a piston moves. For push: the straight line ahead (an immovable
     * block cancels). For pull: the single block one step ahead. Then both grow by SLIME/HONEY
     * adhesion — a slime/honey block drags every adjacent movable off-grid block, recursively.
     */
    private List<UUID> collectMovable(ServerLevel world, Vec3 forward, boolean isPull) {
        java.util.LinkedHashSet<UUID> set = new java.util.LinkedHashSet<>();
        java.util.ArrayDeque<OffGridBlockEntity> queue = new java.util.ArrayDeque<>();
        Vec3 center = this.getBlockCenter();

        if (isPull) {
            OffGridBlockEntity f = findOffGridAt(world, center.add(forward));
            if (f != null && isMovable(f)) { set.add(f.getUUID()); queue.add(f); }
        } else {
            Vec3 probe = center;
            for (int i = 1; i <= PISTON_PUSH_LIMIT; i++) {
                probe = probe.add(forward);
                OffGridBlockEntity f = findOffGridAt(world, probe);
                if (f == null) break;                 // gap — nothing more in the line
                if (!isMovable(f)) return null;        // immovable cancels the whole push
                if (set.add(f.getUUID())) queue.add(f);
            }
        }

        // Slime / honey adhesion: drag adjacent movable blocks along.
        while (!queue.isEmpty()) {
            OffGridBlockEntity b = queue.poll();
            if (!isSticky(b.getRepresentedState())) continue;
            Vec3 bc = b.getBlockCenter();
            for (Direction d : Direction.values()) {
                if (set.size() >= PISTON_PUSH_LIMIT) break;
                OffGridBlockEntity n = findOffGridAt(world, bc.add(d.getUnitVec3()));
                if (n == null || n == this || !isMovable(n)) continue;
                if (set.add(n.getUUID())) queue.add(n);
            }
        }
        return new java.util.ArrayList<>(set);
    }

    private static boolean isMovable(OffGridBlockEntity e) {
        return e.getRepresentedState().getPistonPushReaction() != PushReaction.IMMOVEABLE
                && !e.isPistonHead;
    }

    private static boolean isSticky(BlockState s) {
        return s.is(Blocks.SLIME_BLOCK) || s.is(Blocks.HONEY_BLOCK);
    }

    /** Nearest non-piston-head off-grid block near {@code point}, else null. */
    private OffGridBlockEntity findOffGridAt(ServerLevel world, Vec3 point) {
        double r = 0.3;
        AABB probeBox = new AABB(point.x - r, point.y - r, point.z - r,
                point.x + r, point.y + r, point.z + r);
        OffGridBlockEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (OffGridBlockEntity e : find(world, probeBox,
                e -> e != this && !e.isPistonHead && e != null)) {
            double d = e.getBlockCenter().distanceToSqr(point);
            if (d < bestDist) { bestDist = d; best = e; }
        }
        return best;
    }

    @SuppressWarnings("unchecked")
    private void tickShadowBlockEntity(ServerLevel world) {
        BlockEntity be = world.getBlockEntity(this.shadowPos);
        if (be == null) return;
        BlockState shadowState = world.getBlockState(this.shadowPos);
        BlockEntityTicker<BlockEntity> ticker =
                shadowState.getTicker(world, (BlockEntityType<BlockEntity>) be.getType());
        if (ticker != null) ticker.tick(world, this.shadowPos, shadowState, be);
    }

    private int shadowAirTickCount = 0;

    private void syncFromShadow(ServerLevel world) {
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
                if (display instanceof Display.BlockDisplay blockDisplay) {
                    ((BlockDisplayAccessor) blockDisplay).offgridblocks$setBlockState(shadowState);
                }
            }
            if (shadowState.getBlock() instanceof DoorBlock) openOtherHalf(world, shadowState);
        }
    }

    /** The two halves' hidden blocks aren't next to each other, so vanilla can't swing them together. */
    private void openOtherHalf(ServerLevel world, BlockState door) {
        if (this.siblingUuid == null || !(world.getEntity(this.siblingUuid) instanceof OffGridBlockEntity other)
                || other.shadowPos == null) return;
        BlockState half = world.getBlockState(other.shadowPos);
        if (half.is(door.getBlock()) && half.getValue(DoorBlock.OPEN) != door.getValue(DoorBlock.OPEN)) {
            world.setBlock(other.shadowPos, half.setValue(DoorBlock.OPEN, door.getValue(DoorBlock.OPEN)), Block.UPDATE_CLIENTS);
            other.syncFromShadow(world);
        }
    }

    @Override
    public boolean hurtServer(ServerLevel serverLevel, DamageSource source, float amount) {
        if (this.isRemoved() || !(source.getEntity() instanceof Player player)) return false;
        if (this.isInvulnerableToBase(source)) return false;

        if (!player.hasInfiniteMaterials()) {
            this.spawnAtLocation(serverLevel, new ItemStack(this.getRepresentedState().getBlock()));
        }

        // Also discard the paired half (other door half, other bed half, etc.) so we don't
        // leave an orphan visual, AND so the sibling's damage handler can't be triggered
        // afterward to drop a duplicate item.
        if (this.siblingUuid != null) {
            Entity sibling = serverLevel.getEntity(this.siblingUuid);
            if (sibling instanceof OffGridBlockEntity sib) {
                sib.siblingUuid = null; // break the link before discarding to avoid loops
                sib.discardWithDisplay();
            }
        }

        // Breaking a piece of an obsidian portal frame extinguishes the connected portal.
        if (this.getRepresentedState().is(Blocks.OBSIDIAN)) {
            OffGridPortals.onObsidianBroken(
                    serverLevel, BlockPos.containing(this.getBlockCenter()));
        }

        // Fire any observer that faces this block (it's about to be removed).
        OffGridObservers.notifyChange(serverLevel, BlockPos.containing(this.getBlockCenter()));

        this.discardWithDisplay();
        return true;
    }

    public void discardWithDisplay() {
        if (this.level() instanceof ServerLevel serverLevel) {
            // 1. Harvest the shadow BlockEntity's inventory and drop the items at this entity's
            //    visible position (so the player can pick them up where the chest was, not in the void).
            if (this.shadowPos != null) {
                BlockEntity shadowBe = serverLevel.getBlockEntity(this.shadowPos);
                if (shadowBe instanceof Container inv) {
                    for (int i = 0; i < inv.getContainerSize(); i++) {
                        ItemStack stack = inv.getItem(i);
                        if (!stack.isEmpty()) {
                            ItemEntity drop = new ItemEntity(serverLevel,
                                    this.getX(), this.getY() + 0.5, this.getZ(), stack.copy());
                            serverLevel.addFreshEntity(drop);
                        }
                        inv.setItem(i, ItemStack.EMPTY);
                    }
                }
                ShadowBlockArea.free(serverLevel, this.shadowPos);
                this.shadowPos = null;
            }
            // 2. Remove the invisible light block, if we placed one.
            if (this.lightPos != null) {
                OffGridLight.remove(serverLevel, this.lightPos);
                this.lightPos = null;
            }
            // 3. If this is a piston body with an extended head, remove the head too.
            if (this.pistonHeadUuid != null) {
                Entity head = serverLevel.getEntity(this.pistonHeadUuid);
                if (head instanceof OffGridBlockEntity h) h.discardWithDisplay();
                this.pistonHeadUuid = null;
            }
            // 3b. Remove the piston's redstone-mirror sensor block.
            if (this.pistonSensorPos != null) {
                ShadowBlockArea.free(serverLevel, this.pistonSensorPos);
                this.pistonSensorPos = null;
            }
            // 3c. Remove the observer stand-in (NOTIFY_ALL inside free() makes adjacent observers fire).
            if (this.mirrorStandInPos != null) {
                ShadowBlockArea.free(serverLevel, this.mirrorStandInPos);
                this.mirrorStandInPos = null;
            }
            // 4. Remove the paired BlockDisplay.
            if (this.displayUuid != null) {
                Entity display = serverLevel.getEntity(this.displayUuid);
                if (display != null) display.discard();
            }
        }
        this.discard();
    }

    private static final Codec<List<Float>> FLOATS = Codec.FLOAT.listOf();

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        in.read("DisplayBlockState", BlockState.CODEC).ifPresent(this::setRepresentedState);
        this.displayUuid = in.read("DisplayUuid", UUIDUtil.CODEC).orElse(null);
        this.shadowPos = in.read("ShadowPos", BlockPos.CODEC).orElse(null);
        this.placementYaw = in.getFloatOr("PlacementYaw", 0f);
        this.placementPitch = in.getFloatOr("PlacementPitch", 0f);
        this.pistonHeadUuid = in.read("PistonHeadUuid", UUIDUtil.CODEC).orElse(null);
        this.pistonBodyUuid = in.read("PistonBodyUuid", UUIDUtil.CODEC).orElse(null);
        this.pistonSensorPos = in.read("PistonSensorPos", BlockPos.CODEC).orElse(null);
        this.mirrorStandInPos = in.read("MirrorStandInPos", BlockPos.CODEC).orElse(null);
        this.isPortal = in.getBooleanOr("IsPortal", false);
        this.isPistonHead = in.getBooleanOr("IsPistonHead", false);
        this.pistonSticky = in.getBooleanOr("PistonSticky", false);
        this.extensionTick = in.getIntOr("ExtensionTick", 0);
        this.extensionDir = in.getIntOr("ExtensionDir", 0);
        this.siblingUuid = in.read("SiblingUuid", UUIDUtil.CODEC).orElse(null);
        this.lightPos = in.read("LightPos", BlockPos.CODEC).orElse(null);

        List<Float> tilt = in.read("BlockTilt", FLOATS).orElse(List.of());
        if (tilt.size() == 7) {
            this.entityData.set(BLOCK_ROTATION, new Quaternionf(tilt.get(0), tilt.get(1), tilt.get(2), tilt.get(3)));
            this.entityData.set(BLOCK_ORIGIN, new Vector3f(tilt.get(4), tilt.get(5), tilt.get(6)));
            geometryChanged();
        } else {
            // Saved by a version that only had upright hitboxes: work the angle out from how it was placed.
            Quaternionf rotation = this.isPortal ? new Quaternionf()
                    : this.isPistonHead || getRepresentedState().getBlock() instanceof PistonBaseBlock
                    ? OffGridPlacement.faceAlong(lookVector(this.placementYaw, this.placementPitch))
                    : OffGridPlacement.lookRotation(this.placementYaw, this.placementPitch);
            AABB model = BlockShapes.bounds(getRepresentedState());
            setTilt(rotation, model.getCenter(), model.getYsize());
        }
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput out) {
        out.store("DisplayBlockState", BlockState.CODEC, this.getRepresentedState());
        out.storeNullable("DisplayUuid", UUIDUtil.CODEC, this.displayUuid);
        out.storeNullable("ShadowPos", BlockPos.CODEC, this.shadowPos);
        out.putFloat("PlacementYaw", this.placementYaw);
        out.putFloat("PlacementPitch", this.placementPitch);
        out.storeNullable("PistonHeadUuid", UUIDUtil.CODEC, this.pistonHeadUuid);
        out.storeNullable("PistonBodyUuid", UUIDUtil.CODEC, this.pistonBodyUuid);
        out.storeNullable("PistonSensorPos", BlockPos.CODEC, this.pistonSensorPos);
        out.storeNullable("MirrorStandInPos", BlockPos.CODEC, this.mirrorStandInPos);
        if (this.isPortal) out.putBoolean("IsPortal", true);
        if (this.isPistonHead) out.putBoolean("IsPistonHead", true);
        if (this.pistonSticky) out.putBoolean("PistonSticky", true);
        if (this.extensionTick != 0) out.putInt("ExtensionTick", this.extensionTick);
        if (this.extensionDir != 0) out.putInt("ExtensionDir", this.extensionDir);
        out.storeNullable("SiblingUuid", UUIDUtil.CODEC, this.siblingUuid);
        out.storeNullable("LightPos", BlockPos.CODEC, this.lightPos);
        Quaternionfc q = getBlockRotation();
        Vector3fc o = getBlockOrigin();
        out.store("BlockTilt", FLOATS, List.of(q.x(), q.y(), q.z(), q.w(), o.x(), o.y(), o.z()));
    }
}
