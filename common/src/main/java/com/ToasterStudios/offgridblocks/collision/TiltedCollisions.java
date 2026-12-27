package com.ToasterStudios.offgridblocks.collision;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Where the exact collision maths meets the game. Off-grid blocks are hidden from vanilla's own
 * entity collision and crosshair code (which only know upright boxes) and handled here instead.
 */
public final class TiltedCollisions {
    private static final Direction.Axis[] AXES = {Direction.Axis.X, Direction.Axis.Y, Direction.Axis.Z};

    private TiltedCollisions() {}

    /** The movement allowed for this entity, or null when no off-grid block is near and vanilla should decide. */
    public static @Nullable Vec3 collide(Entity entity, Vec3 movement) {
        AABB box = entity.getBoundingBox();
        if (movement.lengthSqr() == 0 || box.getSize() < 1.0e-7) return null;
        double step = entity.maxUpStep();
        double across = Math.hypot(movement.x, movement.z);
        AABB region = box.expandTowards(movement).inflate(across, 0, across)
                .expandTowards(0, step, 0)
                .expandTowards(0, -Math.min(step, across * 1.75), 0)
                .inflate(1.0e-4);
        Level level = entity.level();
        List<MoveSolver.Placed> tilted = solidsIn(level, entity, region);
        if (tilted.isEmpty()) return null;

        List<VoxelShape> upright = Entity.collectAllColliders(entity, level, region);
        double[] allowed = MoveSolver.solve(
                new double[]{box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ},
                movement.x, movement.y, movement.z, step, entity.onGround(),
                (axis, b, distance) -> Shapes.collide(AXES[axis], new AABB(b[0], b[1], b[2], b[3], b[4], b[5]), upright, distance),
                tilted);
        return new Vec3(allowed[0], allowed[1], allowed[2]);
    }

    private static List<MoveSolver.Placed> solidsIn(Level level, @Nullable Entity mover, AABB region) {
        List<MoveSolver.Placed> found = new ArrayList<>();
        for (OffGridBlockEntity block : level.getEntitiesOfClass(OffGridBlockEntity.class, region)) {
            if (block == mover || !block.isSolid()) continue;
            found.add(new MoveSolver.Placed(block.getCollisionTiltedShape(), block.getX(), block.getY(), block.getZ()));
        }
        return found;
    }

    /** Whether an upright box really overlaps a solid off-grid block. */
    public static boolean overlaps(Level level, @Nullable Entity mover, AABB box) {
        Vec3 c = box.getCenter();
        double ex = box.getXsize() / 2, ey = box.getYsize() / 2, ez = box.getZsize() / 2;
        for (MoveSolver.Placed p : solidsIn(level, mover, box)) {
            if (p.shape().intersects(c.x - p.x(), c.y - p.y(), c.z - p.z(), ex, ey, ez)) return true;
        }
        return false;
    }

    /** Whether a box dropped by {@code height} would land on a surface flat enough to stand on. */
    public static boolean hasFooting(Level level, @Nullable Entity mover, AABB box, double height) {
        Vec3 c = box.getCenter();
        double ex = box.getXsize() / 2, ey = box.getYsize() / 2, ez = box.getZsize() / 2;
        Contact contact = new Contact();
        for (MoveSolver.Placed p : solidsIn(level, mover, box.expandTowards(0, -height, 0))) {
            p.shape().sweep(c.x - p.x(), c.y - p.y(), c.z - p.z(), ex, ey, ez, 0, -height, 0, contact);
        }
        return contact.hit && contact.ny >= MoveSolver.WALKABLE;
    }

    public static Predicate<Entity> notOffGrid(Predicate<Entity> filter) {
        return e -> !(e instanceof OffGridBlockEntity) && filter.test(e);
    }

    /** The nearest off-grid block the line really touches, if it's nearer than {@code other}. */
    public static @Nullable EntityHitResult nearest(Level level, @Nullable Entity except, Vec3 from, Vec3 to, AABB box,
                                                    Predicate<Entity> filter, double maxDistanceSqr,
                                                    @Nullable EntityHitResult other) {
        double limit = maxDistanceSqr;
        if (other != null) limit = Math.min(limit, from.distanceToSqr(other.getLocation()));
        EntityHitResult best = other;
        for (OffGridBlockEntity block : level.getEntitiesOfClass(OffGridBlockEntity.class, box)) {
            if (block == except || !filter.test(block)) continue;
            Contact hit = block.raycast(from, to);
            if (hit == null) continue;
            Vec3 at = from.lerp(to, hit.time);
            double distance = from.distanceToSqr(at);
            if (distance < limit) {
                limit = distance;
                best = new EntityHitResult(block, at);
            }
        }
        return best;
    }
}
