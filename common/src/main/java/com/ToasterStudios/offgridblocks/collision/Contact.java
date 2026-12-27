package com.ToasterStudios.offgridblocks.collision;

/** The nearest hit found so far: how far along the move it is, and which way the surface faces. */
public final class Contact {
    public double time = 1;
    public double nx, ny, nz;
    public boolean hit;

    public Contact reset() {
        time = 1;
        nx = ny = nz = 0;
        hit = false;
        return this;
    }
}
