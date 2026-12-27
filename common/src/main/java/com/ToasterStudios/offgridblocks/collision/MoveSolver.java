package com.ToasterStudios.offgridblocks.collision;

import java.util.List;

/**
 * Works out how far an entity can really move when tilted blocks are nearby.
 *
 * <p>It keeps vanilla's rules (vertical first, then the longer horizontal axis, then stepping up)
 * and adds what upright boxes never need: walking up and down a slope at normal speed, and sliding
 * along a wall that isn't lined up with the grid instead of sticking to it.
 *
 * <p>No Minecraft types in here, so all of it can be tested without starting the game.
 */
public final class MoveSolver {
    /** Ordinary upright collision: everything in the world except tilted blocks. Axis 0=x, 1=y, 2=z. */
    public interface World {
        double clip(int axis, double[] box, double distance);
    }

    public record Placed(TiltedShape shape, double x, double y, double z) {}

    /** Surfaces up to 60 degrees can be walked on. Anything steeper is a wall. */
    private static final double WALKABLE = 0.5;
    private static final double WALKABLE_SLOPE = 1.75; // a touch over tan(60 degrees)
    private static final double TINY = 1.0e-7;

    private final World world;
    private final List<Placed> tilted;
    private final Contact contact = new Contact();
    private final Contact wall = new Contact();

    private MoveSolver(World world, List<Placed> tilted) {
        this.world = world;
        this.tilted = tilted;
    }

    /** @param box {minX, minY, minZ, maxX, maxY, maxZ}, not modified */
    public static double[] solve(double[] box, double mx, double my, double mz, double stepHeight,
                                 boolean onGround, World world, List<Placed> tilted) {
        return new MoveSolver(world, tilted).solve(box, mx, my, mz, stepHeight, onGround);
    }

    private double[] solve(double[] start, double mx, double my, double mz, double stepHeight, boolean onGround) {
        double[] box = start.clone();
        double y = moveAxis(box, 1, my);
        boolean landed = my < 0 && y != my;
        double[] flat = horizontal(box, mx, mz);
        double x = flat[0], z = flat[1];
        boolean blocked = x != mx || z != mz;
        boolean hitTiltedWall = wall.hit;
        double wallX = wall.nx, wallZ = wall.nz;

        if (blocked && stepHeight > 0 && (landed || onGround)) {
            double[] raised = start.clone();
            double base = landed ? y : 0;
            offset(raised, 0, base, 0);
            double up = moveAxis(raised, 1, stepHeight);
            double[] stepped = horizontal(raised, mx, mz);
            double down = up > 0 ? moveAxis(raised, 1, -up) : 0;
            boolean footing = !contact.hit || contact.ny >= WALKABLE;
            if (footing && sq(stepped[0]) + sq(stepped[1]) > sq(x) + sq(z) + TINY) {
                x = stepped[0];
                z = stepped[1];
                y = base + up + down;
                box = raised;
                blocked = x != mx || z != mz;
                hitTiltedWall = wall.hit;
                wallX = wall.nx;
                wallZ = wall.nz;
            }
        }

        if (blocked && hitTiltedWall) {
            double length = Math.hypot(wallX, wallZ);
            if (length > 0.1) {
                wallX /= length;
                wallZ /= length;
                double restX = mx - x, restZ = mz - z;
                double into = restX * wallX + restZ * wallZ;
                double[] slid = slide(box, restX - into * wallX, restZ - into * wallZ);
                x += slid[0];
                z += slid[1];
            }
        }

        // Going downhill, stay on the slope rather than hopping off it every tick.
        if ((onGround || landed) && my <= 0) {
            double travelled = Math.hypot(x, z);
            if (travelled > 1.0e-4) {
                double reach = Math.min(stepHeight, travelled * WALKABLE_SLOPE);
                double[] probe = box.clone();
                double down = reach > 0 ? moveAxis(probe, 1, -reach) : 0;
                if (contact.hit && down < 0 && contact.ny >= WALKABLE && contact.ny < 0.99999) y += down;
            }
        }
        return new double[]{x, y, z};
    }

    /** Both horizontal axes, longer one first like vanilla. Leaves the last tilted wall in {@link #wall}. */
    private double[] horizontal(double[] box, double mx, double mz) {
        wall.reset();
        double x = 0, z = 0;
        boolean zFirst = Math.abs(mx) < Math.abs(mz);
        if (zFirst) {
            z = moveAxis(box, 2, mz);
            rememberWall();
        }
        x = moveAxis(box, 0, mx);
        rememberWall();
        if (!zFirst) {
            z = moveAxis(box, 2, mz);
            rememberWall();
        }
        return new double[]{x, z};
    }

    private void rememberWall() {
        if (!contact.hit) return;
        wall.hit = true;
        wall.nx = contact.nx;
        wall.ny = contact.ny;
        wall.nz = contact.nz;
    }

    /** Move the box along one axis as far as it goes. {@link #contact} tells whether a tilted block stopped it. */
    private double moveAxis(double[] box, int axis, double distance) {
        contact.reset();
        if (Math.abs(distance) < TINY) return 0;
        double allowed = world.clip(axis, box, distance);
        if (Math.abs(allowed) < TINY) return 0;
        sweep(box, axis == 0 ? allowed : 0, axis == 1 ? allowed : 0, axis == 2 ? allowed : 0);
        if (contact.hit) {
            allowed *= contact.time;
            if (Math.abs(allowed) < TINY) return 0;
        }
        offset(box, axis == 0 ? allowed : 0, axis == 1 ? allowed : 0, axis == 2 ? allowed : 0);
        return allowed;
    }

    private double[] slide(double[] box, double sx, double sz) {
        double[] none = {0, 0};
        if (Math.hypot(sx, sz) < 1.0e-4) return none;
        contact.reset();
        sweep(box, sx, 0, sz);
        sx *= contact.time;
        sz *= contact.time;
        double[] moved = box.clone();
        double x = world.clip(0, moved, sx);
        offset(moved, x, 0, 0);
        double z = world.clip(2, moved, sz);
        offset(moved, 0, 0, z);
        if ((x != sx || z != sz) && intersects(moved)) return none;
        System.arraycopy(moved, 0, box, 0, 6);
        return new double[]{x, z};
    }

    private void sweep(double[] b, double vx, double vy, double vz) {
        double ex = (b[3] - b[0]) / 2, ey = (b[4] - b[1]) / 2, ez = (b[5] - b[2]) / 2;
        double cx = b[0] + ex, cy = b[1] + ey, cz = b[2] + ez;
        for (Placed p : tilted) {
            p.shape.sweep(cx - p.x, cy - p.y, cz - p.z, ex, ey, ez, vx, vy, vz, contact);
        }
    }

    private boolean intersects(double[] b) {
        double ex = (b[3] - b[0]) / 2, ey = (b[4] - b[1]) / 2, ez = (b[5] - b[2]) / 2;
        double cx = b[0] + ex, cy = b[1] + ey, cz = b[2] + ez;
        for (Placed p : tilted) {
            if (p.shape.intersects(cx - p.x, cy - p.y, cz - p.z, ex, ey, ez)) return true;
        }
        return false;
    }

    private static void offset(double[] b, double x, double y, double z) {
        b[0] += x;
        b[3] += x;
        b[1] += y;
        b[4] += y;
        b[2] += z;
        b[5] += z;
    }

    private static double sq(double v) {
        return v * v;
    }
}
