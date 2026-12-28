package com.ToasterStudios.offgridblocks.collision;

import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * One box of a block's shape at the block's real rotation.
 *
 * <p>Vanilla can only collide axis-aligned boxes, so this does the exact maths itself: the
 * separating-axis test for two boxes, extended over time so that a moving entity stops precisely on
 * the tilted face instead of on a straight box around it. Entities' own boxes stay upright, as they
 * are everywhere else in the game.
 *
 * <p>Coordinates are relative to the owning entity's position, which keeps full precision far from
 * spawn and lets a box be cached for as long as its block doesn't change.
 */
public final class TiltedBox {
    /** Overlaps shallower than this count as touching. Same idea as vanilla's 1.0E-7 margin. */
    public static final double EPSILON = 1.0e-5;
    /** Directions within this (per block travelled) of a face count as sliding along it. */
    private static final double PARALLEL = 1.0e-7;

    final double cx, cy, cz;
    final double hx, hy, hz;
    /** The box's own x, y and z directions, one row each. */
    final double[] u = new double[9];
    /** Unit separating axes: 3 world axes, 3 box axes, and up to 9 edge-edge axes. */
    private final double[] axes;
    /** Half the box's length along each separating axis. */
    private final double[] reach;

    /** The box min..max in block space, turned by {@code rotation} and then moved by {@code origin}. */
    public TiltedBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                     Quaterniondc rotation, double originX, double originY, double originZ) {
        Vector3d c = rotation.transform(new Vector3d((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2));
        cx = c.x + originX;
        cy = c.y + originY;
        cz = c.z + originZ;
        hx = (maxX - minX) / 2;
        hy = (maxY - minY) / 2;
        hz = (maxZ - minZ) / 2;
        for (int i = 0; i < 3; i++) {
            Vector3d a = rotation.transform(new Vector3d(i == 0 ? 1 : 0, i == 1 ? 1 : 0, i == 2 ? 1 : 0)).normalize();
            u[i * 3] = a.x;
            u[i * 3 + 1] = a.y;
            u[i * 3 + 2] = a.z;
        }

        double[] found = new double[45];
        int n = 0;
        for (int i = 0; i < 3; i++) found[n++ * 3 + i] = 1;
        for (int i = 0; i < 3; i++) {
            System.arraycopy(u, i * 3, found, n++ * 3, 3);
        }
        for (int world = 0; world < 3; world++) {
            for (int j = 0; j < 3; j++) {
                double ax = u[j * 3], ay = u[j * 3 + 1], az = u[j * 3 + 2];
                double x = world == 0 ? 0 : world == 1 ? az : -ay;
                double y = world == 0 ? -az : world == 1 ? 0 : ax;
                double z = world == 0 ? ay : world == 1 ? -ax : 0;
                double length = Math.sqrt(x * x + y * y + z * z);
                if (length < 1.0e-4) continue; // edges are parallel, a face axis already covers it
                found[n * 3] = x / length;
                found[n * 3 + 1] = y / length;
                found[n * 3 + 2] = z / length;
                n++;
            }
        }
        axes = java.util.Arrays.copyOf(found, n * 3);
        reach = new double[n];
        for (int i = 0; i < n; i++) reach[i] = reachAlong(axes[i * 3], axes[i * 3 + 1], axes[i * 3 + 2]);
    }

    private double reachAlong(double x, double y, double z) {
        return hx * Math.abs(u[0] * x + u[1] * y + u[2] * z)
                + hy * Math.abs(u[3] * x + u[4] * y + u[5] * z)
                + hz * Math.abs(u[6] * x + u[7] * y + u[8] * z);
    }

    double reachX() { return reach[0]; }
    double reachY() { return reach[1]; }
    double reachZ() { return reach[2]; }

    /** Whether an upright box (centre and half sizes) really overlaps this one, beyond touching. */
    public boolean intersects(double ax, double ay, double az, double ex, double ey, double ez) {
        double dx = cx - ax, dy = cy - ay, dz = cz - az;
        for (int i = 0; i < reach.length; i++) {
            double lx = axes[i * 3], ly = axes[i * 3 + 1], lz = axes[i * 3 + 2];
            double r = reach[i] + ex * Math.abs(lx) + ey * Math.abs(ly) + ez * Math.abs(lz);
            if (Math.abs(dx * lx + dy * ly + dz * lz) >= r - EPSILON) return false;
        }
        return true;
    }

    /**
     * Move an upright box by (vx, vy, vz) and find where it first meets this one. If that is sooner
     * than {@code out.time}, {@code out} is updated with the time (0..1) and the face's normal.
     * A box that already overlaps this one is let through, so nothing can get stuck inside.
     */
    public void sweep(double ax, double ay, double az, double ex, double ey, double ez,
                      double vx, double vy, double vz, Contact out) {
        double dx = cx - ax, dy = cy - ay, dz = cz - az;
        double parallel = PARALLEL * Math.sqrt(vx * vx + vy * vy + vz * vz);
        double enter = -1, exit = Double.MAX_VALUE;
        double nx = 0, ny = 0, nz = 0;
        for (int i = 0; i < reach.length; i++) {
            double lx = axes[i * 3], ly = axes[i * 3 + 1], lz = axes[i * 3 + 2];
            double r = reach[i] + ex * Math.abs(lx) + ey * Math.abs(ly) + ez * Math.abs(lz);
            double distance = dx * lx + dy * ly + dz * lz;
            double speed = vx * lx + vy * ly + vz * lz;
            // Flip the axis so that it points from the entity to this box.
            double side = distance < 0 ? -1 : 1;
            distance *= side;
            speed *= side;
            if (distance >= r - EPSILON) {
                if (speed <= parallel) return; // apart on this axis, and not getting closer
                double time = Math.max(0, (distance - r) / speed);
                if (time >= out.time) return;
                if (time > enter) {
                    enter = time;
                    nx = -side * lx;
                    ny = -side * ly;
                    nz = -side * lz;
                }
                exit = Math.min(exit, (distance + r) / speed);
            } else if (speed > parallel) {
                exit = Math.min(exit, (distance + r) / speed);
            } else if (speed < -parallel) {
                exit = Math.min(exit, (r - distance) / -speed);
            }
        }
        if (enter < 0 || enter >= exit) return;
        out.time = enter;
        out.nx = nx;
        out.ny = ny;
        out.nz = nz;
        out.hit = true;
    }

    /** Ray from (ox, oy, oz) along (dx, dy, dz). Same contract as {@link #sweep}. */
    public void raycast(double ox, double oy, double oz, double dx, double dy, double dz, Contact out) {
        double rx = ox - cx, ry = oy - cy, rz = oz - cz;
        double enter = 0, exit = 1;
        int face = -1;
        double sign = 0;
        for (int i = 0; i < 3; i++) {
            double x = u[i * 3], y = u[i * 3 + 1], z = u[i * 3 + 2];
            double start = rx * x + ry * y + rz * z;
            double step = dx * x + dy * y + dz * z;
            double half = i == 0 ? hx : i == 1 ? hy : hz;
            if (Math.abs(step) < 1.0e-12) {
                if (Math.abs(start) > half) return;
                continue;
            }
            double near = (-Math.copySign(half, step) - start) / step;
            double far = (Math.copySign(half, step) - start) / step;
            if (near > enter) {
                enter = near;
                face = i;
                sign = -Math.signum(step);
            }
            exit = Math.min(exit, far);
            if (enter > exit) return;
        }
        if (enter >= out.time) return;
        out.time = enter;
        out.hit = true;
        if (face >= 0) {
            out.nx = sign * u[face * 3];
            out.ny = sign * u[face * 3 + 1];
            out.nz = sign * u[face * 3 + 2];
        } else { // started inside: report the face the ray looks at from within, back towards the viewer
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            out.nx = -dx / length;
            out.ny = -dy / length;
            out.nz = -dz / length;
        }
    }

    /** Corner 0..7: bit 0 picks the +x side, bit 1 +y, bit 2 +z, in the block's own directions. */
    public Vector3d corner(int index) {
        double x = (index & 1) == 0 ? -hx : hx;
        double y = (index & 2) == 0 ? -hy : hy;
        double z = (index & 4) == 0 ? -hz : hz;
        return new Vector3d(
                cx + x * u[0] + y * u[3] + z * u[6],
                cy + x * u[1] + y * u[4] + z * u[7],
                cz + x * u[2] + y * u[5] + z * u[8]);
    }
}
