package com.ToasterStudios.offgridblocks.collision;

import org.joml.Quaterniondc;

import java.util.List;

/**
 * A block's whole shape (one box for a slab, several for stairs) at its real rotation, relative to
 * the position of the entity that owns it.
 */
public final class TiltedShape {
    public static final TiltedShape EMPTY = new TiltedShape(new TiltedBox[0]);

    public final TiltedBox[] boxes;
    /** Upright bounds around the tilted boxes, used only to find candidates quickly. */
    public final double minX, minY, minZ, maxX, maxY, maxZ;

    private TiltedShape(TiltedBox[] boxes) {
        this.boxes = boxes;
        double x0 = Double.MAX_VALUE, y0 = x0, z0 = x0, x1 = -x0, y1 = x1, z1 = x1;
        for (TiltedBox b : boxes) {
            x0 = Math.min(x0, b.cx - b.reachX());
            y0 = Math.min(y0, b.cy - b.reachY());
            z0 = Math.min(z0, b.cz - b.reachZ());
            x1 = Math.max(x1, b.cx + b.reachX());
            y1 = Math.max(y1, b.cy + b.reachY());
            z1 = Math.max(z1, b.cz + b.reachZ());
        }
        minX = x0;
        minY = y0;
        minZ = z0;
        maxX = x1;
        maxY = y1;
        maxZ = z1;
    }

    /** @param boxes each {minX, minY, minZ, maxX, maxY, maxZ} in block space */
    public static TiltedShape of(List<double[]> boxes, Quaterniondc rotation, double ox, double oy, double oz) {
        if (boxes.isEmpty()) return EMPTY;
        TiltedBox[] tilted = new TiltedBox[boxes.size()];
        for (int i = 0; i < tilted.length; i++) {
            double[] b = boxes.get(i);
            tilted[i] = new TiltedBox(b[0], b[1], b[2], b[3], b[4], b[5], rotation, ox, oy, oz);
        }
        return new TiltedShape(tilted);
    }

    public boolean isEmpty() {
        return boxes.length == 0;
    }

    public boolean intersects(double ax, double ay, double az, double ex, double ey, double ez) {
        for (TiltedBox b : boxes) if (b.intersects(ax, ay, az, ex, ey, ez)) return true;
        return false;
    }

    public void sweep(double ax, double ay, double az, double ex, double ey, double ez,
                      double vx, double vy, double vz, Contact out) {
        for (TiltedBox b : boxes) b.sweep(ax, ay, az, ex, ey, ez, vx, vy, vz, out);
    }

    public void raycast(double ox, double oy, double oz, double dx, double dy, double dz, Contact out) {
        for (TiltedBox b : boxes) b.raycast(ox, oy, oz, dx, dy, dz, out);
    }
}
