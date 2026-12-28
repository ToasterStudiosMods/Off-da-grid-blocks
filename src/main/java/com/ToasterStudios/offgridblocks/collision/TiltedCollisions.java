package com.ToasterStudios.offgridblocks.collision;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.util.math.Direction;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraft.util.math.Box;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.util.shape.VoxelShape;
import org.jetbrains.annotations.Nullable;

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
    public static @Nullable Vec3d collide(Entity entity, Vec3d movement) {
        Box box = entity.getBoundingBox();
        if (movement.lengthSquared() == 0 || box.getAverageSideLength() < 1.0e-7) return null;
        double step = entity.getStepHeight();
        // Falling onto a steep face pushes sideways by up to 0.58 of the fall (the tangent of 30 degrees).
        double across = Math.hypot(movement.x, movement.z) + Math.max(0, -movement.y) * 0.6;
        Box region = box.stretch(movement).expand(across, 0, across)
                .stretch(0, step, 0)
                .stretch(0, -Math.min(step, across * 1.75), 0)
                .expand(1.0e-4);
        World level = entity.getWorld();
        List<MoveSolver.Placed> tilted = solidsIn(level, entity, region);
        if (tilted.isEmpty()) return null;

        List<VoxelShape> upright = upright(entity, level, region);
        double[] allowed = MoveSolver.solve(
                new double[]{box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ},
                movement.x, movement.y, movement.z, step, entity.isOnGround(),
                (axis, b, distance) -> VoxelShapes.calculateMaxOffset(AXES[axis], new Box(b[0], b[1], b[2], b[3], b[4], b[5]), upright, distance),
                tilted);
        return new Vec3d(allowed[0], allowed[1], allowed[2]);
    }

    /** Everything vanilla would collide with: blocks, the world border, and boats and the like. */
    private static List<VoxelShape> upright(Entity entity, World level, Box region) {
        List<VoxelShape> shapes = new ArrayList<>(level.getEntityCollisions(entity, region));
        if (level.getWorldBorder().canCollide(entity, region)) shapes.add(level.getWorldBorder().asVoxelShape());
        level.getBlockCollisions(entity, region).forEach(shapes::add);
        return shapes;
    }

    private static List<MoveSolver.Placed> solidsIn(World level, @Nullable Entity mover, Box region) {
        List<MoveSolver.Placed> found = new ArrayList<>();
        for (OffGridBlockEntity block : level.getEntitiesByClass(OffGridBlockEntity.class, region, e -> true)) {
            if (block == mover || !block.isSolid()) continue;
            found.add(new MoveSolver.Placed(block.getCollisionTiltedShape(), block.getX(), block.getY(), block.getZ()));
        }
        return found;
    }

    /** Whether an upright box really overlaps a solid off-grid block. */
    public static boolean overlaps(World level, @Nullable Entity mover, Box box) {
        Vec3d c = box.getCenter();
        double ex = box.getLengthX() / 2, ey = box.getLengthY() / 2, ez = box.getLengthZ() / 2;
        for (MoveSolver.Placed p : solidsIn(level, mover, box)) {
            if (p.shape().intersects(c.x - p.x(), c.y - p.y(), c.z - p.z(), ex, ey, ez)) return true;
        }
        return false;
    }

    /** Whether a box dropped by {@code height} would land on a surface flat enough to stand on. */
    public static boolean hasFooting(World level, @Nullable Entity mover, Box box, double height) {
        Vec3d c = box.getCenter();
        double ex = box.getLengthX() / 2, ey = box.getLengthY() / 2, ez = box.getLengthZ() / 2;
        Contact contact = new Contact();
        for (MoveSolver.Placed p : solidsIn(level, mover, box.stretch(0, -height, 0))) {
            p.shape().sweep(c.x - p.x(), c.y - p.y(), c.z - p.z(), ex, ey, ez, 0, -height, 0, contact);
        }
        return contact.hit && contact.ny >= MoveSolver.WALKABLE;
    }

    public static Predicate<Entity> notOffGrid(Predicate<Entity> filter) {
        return e -> !(e instanceof OffGridBlockEntity) && filter.test(e);
    }

    /** The nearest off-grid block the line really touches, if it's nearer than {@code other}. */
    public static @Nullable EntityHitResult nearest(World level, @Nullable Entity except, Vec3d from, Vec3d to, Box box,
                                                    Predicate<Entity> filter, double maxDistanceSqr,
                                                    @Nullable EntityHitResult other) {
        double limit = maxDistanceSqr;
        if (other != null) limit = Math.min(limit, from.squaredDistanceTo(other.getPos()));
        EntityHitResult best = other;
        for (OffGridBlockEntity block : level.getEntitiesByClass(OffGridBlockEntity.class, box, e -> true)) {
            if (block == except || !filter.test(block)) continue;
            Contact hit = block.raycast(from, to);
            if (hit == null) continue;
            Vec3d at = from.lerp(to, hit.time);
            double distance = from.squaredDistanceTo(at);
            if (distance < limit) {
                limit = distance;
                best = new EntityHitResult(block, at);
            }
        }
        return best;
    }
}
