package com.ToasterStudios.offgridblocks.collision;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Measures the collision maths against independent, brute-force answers. */
class TiltedCollisionTest {
    private static final double[][][] SHAPES = {
            {{0, 0, 0, 1, 1, 1}},                                     // full block
            {{0, 0, 0, 1, 0.5, 1}},                                   // slab
            {{0, 0, 0, 1, 0.5, 1}, {0, 0.5, 0, 1, 1, 0.5}},           // stairs
            {{0.375, 0, 0.375, 0.625, 1, 0.625}},                     // fence post
            {{0, 0, 0, 1, 0.0625, 1}},                                // carpet
    };
    private static final MoveSolver.World EMPTY = (axis, box, d) -> d;

    /** Yaw then pitch, the way the mod turns a block to match the player's view. */
    private static Quaterniond look(double yaw, double pitch) {
        return new Quaterniond().rotateY(Math.toRadians(-yaw)).rotateX(Math.toRadians(pitch));
    }

    private static TiltedShape centred(double[][] boxes, Quaterniond q) {
        Vector3d c = q.transform(new Vector3d(0.5, 0.5, 0.5));
        return TiltedShape.of(List.of(boxes), q, -c.x, -c.y, -c.z);
    }

    /** Independent check: is a point inside the block, by turning the point back into block space? */
    private static boolean inside(double[][] boxes, Quaterniond q, Vector3d p, double margin) {
        Vector3d l = new Quaterniond(q).conjugate().transform(new Vector3d(p)).add(0.5, 0.5, 0.5);
        for (double[] b : boxes) {
            if (l.x > b[0] - margin && l.x < b[3] + margin && l.y > b[1] - margin && l.y < b[4] + margin
                    && l.z > b[2] - margin && l.z < b[5] + margin) return true;
        }
        return false;
    }

    private static Quaterniond randomLook(Random r) {
        return look(r.nextDouble() * 360 - 180, r.nextDouble() * 180 - 90);
    }

    @Test
    void crosshairMatchesTheTiltedShape() {
        Random r = new Random(1);
        double worst = 0;
        int hits = 0;
        for (int n = 0; n < 20_000; n++) {
            double[][] boxes = SHAPES[n % SHAPES.length];
            Quaterniond q = randomLook(r);
            TiltedShape s = centred(boxes, q);
            Vector3d from = new Vector3d(r.nextGaussian(), r.nextGaussian(), r.nextGaussian()).normalize(3);
            Vector3d to = new Vector3d(r.nextDouble() - .5, r.nextDouble() - .5, r.nextDouble() - .5).mul(1.6).sub(from).mul(2);
            Contact c = new Contact();
            s.raycast(from.x, from.y, from.z, to.x, to.y, to.z, c);
            // March along the ray until the brute-force test says we're in.
            double step = 1.0 / 2000, first = -1;
            for (double t = 0; t <= 1; t += step) {
                if (inside(boxes, q, new Vector3d(to).mul(t).add(from), 0)) { first = t; break; }
            }
            if (first >= 0) {
                assertTrue(c.hit, "missed a block that is there");
                double error = Math.abs(first - c.time);
                assertTrue(error <= step + 1e-9, "hit is off by " + error * to.length());
                Vector3d p = new Vector3d(to).mul(c.time).add(from);
                assertTrue(inside(boxes, q, p, 1e-9), "hit point isn't on the surface");
                hits++;
                worst = Math.max(worst, error * to.length());
            } else if (c.hit) { // may only be a corner thinner than one march step
                Vector3d p = new Vector3d(to).mul(c.time).add(from);
                assertTrue(inside(boxes, q, p, 1e-9), "hit empty space");
            }
        }
        assertTrue(hits > 5000);
        System.out.printf("raycast: %d hits, all on the real surface%n", hits);
    }

    @Test
    void sweepStopsExactlyAtTheSurface() {
        Random r = new Random(2);
        double worst = 0;
        int hits = 0;
        for (int n = 0; n < 200_000; n++) {
            double[][] boxes = SHAPES[n % SHAPES.length];
            Quaterniond q = randomLook(r);
            TiltedShape s = centred(boxes, q);
            double ex = 0.1 + r.nextDouble() * 0.4, ey = 0.1 + r.nextDouble() * 0.9, ez = ex;
            int axis = r.nextInt(3);
            double[] a = {r.nextDouble() * 3 - 1.5, r.nextDouble() * 3 - 1.5, r.nextDouble() * 3 - 1.5};
            double dir = r.nextBoolean() ? 4 : -4;
            a[axis] = -Math.signum(dir) * 2.5;
            double[] v = {0, 0, 0};
            v[axis] = dir;
            Contact c = new Contact();
            s.sweep(a[0], a[1], a[2], ex, ey, ez, v[0], v[1], v[2], c);
            if (!c.hit) {
                for (double t = 0; t <= 1; t += 0.01) {
                    assertFalse(s.intersects(a[0] + v[0] * t, a[1] + v[1] * t, a[2] + v[2] * t, ex, ey, ez), "went through");
                }
                continue;
            }
            hits++;
            assertFalse(s.intersects(a[0] + v[0] * c.time, a[1] + v[1] * c.time, a[2] + v[2] * c.time, ex, ey, ez), "stopped inside");
            // Just past the contact it must overlap, so it can't have stopped early either. Find how much
            // further it takes by bisection; anything over a hair would be a visible gap.
            double lo = c.time, hi = c.time;
            for (double d = 1e-6; d < 0.2; d *= 1.5) {
                double t = c.time + d;
                if (s.intersects(a[0] + v[0] * t, a[1] + v[1] * t, a[2] + v[2] * t, ex, ey, ez)) { hi = t; break; }
            }
            if (hi > lo) worst = Math.max(worst, gap(boxes, q, a, v, c.time, ex, ey, ez));
        }
        assertTrue(hits > 50_000);
        assertTrue(worst < 1e-3, "gap " + worst);
        System.out.printf("sweep: %d contacts, worst gap to the surface %.7f blocks%n", hits, worst);
    }

    /** Smallest distance between the moved box and the block along the 15 separating directions' worst case. */
    private static double gap(double[][] boxes, Quaterniond q, double[] a, double[] v, double t, double ex, double ey, double ez) {
        // Grow the entity's box slightly: if a 0.0002 larger box overlaps, the gap is below that.
        TiltedShape s = centred(boxes, q);
        double g = 0.0002;
        return s.intersects(a[0] + v[0] * t, a[1] + v[1] * t, a[2] + v[2] * t, ex + g, ey + g, ez + g) ? g : 1;
    }

    @Test
    void overlapAgreesWithPointSampling() {
        Random r = new Random(3);
        for (int n = 0; n < 4000; n++) {
            double[][] boxes = SHAPES[n % SHAPES.length];
            Quaterniond q = randomLook(r);
            TiltedShape s = centred(boxes, q);
            double ax = r.nextDouble() * 2 - 1, ay = r.nextDouble() * 2 - 1, az = r.nextDouble() * 2 - 1;
            double e = 0.3;
            boolean sampled = false;
            for (int i = 0; i <= 12 && !sampled; i++) for (int j = 0; j <= 12 && !sampled; j++) for (int k = 0; k <= 12; k++) {
                if (inside(boxes, q, new Vector3d(ax - e + e * i / 6, ay - e + e * j / 6, az - e + e * k / 6), -2e-5)) { sampled = true; break; }
            }
            if (sampled) assertTrue(s.intersects(ax, ay, az, e, e, e));
            boolean far = !s.intersects(ax, ay, az, e, e, e);
            if (far) assertFalse(sampled);
        }
    }

    // --- walking ---

    private static final double[] PLAYER = {-0.3, 0, -0.3, 0.3, 1.8, 0.3};

    private static double[] at(double x, double y, double z) {
        return new double[]{PLAYER[0] + x, PLAYER[1] + y, PLAYER[2] + z, PLAYER[3] + x, PLAYER[4] + y, PLAYER[5] + z};
    }

    private static void apply(double[] box, double[] m) {
        for (int i = 0; i < 6; i++) box[i] += m[i % 3];
    }

    private static MoveSolver.World floor(double y) {
        return (axis, b, d) -> axis == 1 && d < 0 ? Math.min(0, Math.max(d, y - b[1])) : d;
    }

    /** A long flat ramp rising towards +z at the given angle, its top surface passing through the origin. */
    private static List<MoveSolver.Placed> ramp(double degrees) {
        Quaterniond q = new Quaterniond().rotateX(Math.toRadians(-degrees));
        Vector3d c = q.transform(new Vector3d(0, 1, 0));
        return List.of(new MoveSolver.Placed(TiltedShape.of(
                List.<double[]>of(new double[]{-5, 0, -50, 5, 1, 50}), q, -c.x, -c.y, -c.z), 0, 0, 0));
    }

    @Test
    void walksUpAndDownRampsAtFullSpeed() {
        for (double angle : new double[]{5, 15, 30, 45, 55}) {
            List<MoveSolver.Placed> ramp = ramp(angle);
            double[] box = at(0, 3, 0);
            for (int i = 0; i < 80; i++) apply(box, MoveSolver.solve(box, 0, -0.5, 0, 0.6, false, EMPTY, ramp));
            // The upright box rests on its uphill edge.
            assertEquals(0.3 * Math.tan(Math.toRadians(angle)), box[1], 1e-4);
            for (int dir : new int[]{1, -1}) {
                double z0 = box[2], y0 = box[1];
                for (int i = 0; i < 20; i++) {
                    double[] m = MoveSolver.solve(box, 0, -0.0784, 0.2 * dir, 0.6, true, EMPTY, ramp);
                    assertEquals(0.2 * dir, m[2], 1e-9, "lost speed on a " + angle + " degree ramp");
                    assertNotEquals(-0.0784, m[1], "left the ground on a " + angle + " degree ramp");
                    apply(box, m);
                }
                assertEquals(4 * dir, box[2] - z0, 1e-6);
                assertEquals(4 * dir * Math.tan(Math.toRadians(angle)), box[1] - y0, 1e-3);
            }
        }
    }

    @Test
    void steepFacesAreWalls() {
        for (double angle : new double[]{65, 75, 85}) {
            List<MoveSolver.Placed> ramp = ramp(angle);
            double[] box = at(0, 0, -3);
            for (int i = 0; i < 60; i++) apply(box, MoveSolver.solve(box, 0, -0.0784, 0.2, 0.6, true, floor(0), ramp));
            assertEquals(0, box[1], 1e-6, "climbed a " + angle + " degree wall");
            assertEquals(0, box[5], 1e-3, "stopped short of the surface");
        }
    }

    @Test
    void slidesDownSteepFacesInsteadOfHangingOnThem() {
        for (double angle : new double[]{62, 70, 80, 87}) {
            for (double push : new double[]{0, 0.1}) {
                List<MoveSolver.Placed> ramp = ramp(angle);
                double[] box = at(0, 4, 4 / Math.tan(Math.toRadians(angle)) - 0.35);
                double vy = 0;
                int ticks = 0;
                while (box[1] > 1e-6 && ticks++ < 60) {
                    vy = (vy - 0.08) * 0.98;
                    double[] m = MoveSolver.solve(box, 0, vy, push, 0.6, false, floor(0), ramp);
                    apply(box, m);
                    if (box[1] > 1e-6) assertEquals(vy, m[1], 0, "caught on a " + angle + " degree face at height " + box[1]);
                    assertFalse(overlaps(ramp, box));
                    // The server replays the client's move from the same place, and has to get the same answer.
                    double[] was = box.clone();
                    for (int i = 0; i < 6; i++) was[i] -= m[i % 3];
                    double[] again = MoveSolver.solve(was, m[0], m[1], m[2], 0.6, false, floor(0), ramp);
                    assertArrayEquals(m, again, 1e-3, "server disagrees on a " + angle + " degree face");
                }
                assertTrue(ticks < 40, "took too long to come down a " + angle + " degree face");
            }
        }
    }

    @Test
    void cannotHopUpSteepFaces() {
        for (double angle : new double[]{62, 70, 80, 87}) {
            List<MoveSolver.Placed> ramp = ramp(angle);
            double[] box = at(0, 0, -1.5);
            double vy = 0, top = 0;
            boolean ground = true;
            for (int t = 0; t < 400; t++) {
                vy = ground ? 0.42 : (vy - 0.08) * 0.98;
                double[] m = MoveSolver.solve(box, 0, vy, 0.2, 0.6, ground, floor(0), ramp);
                ground = vy < 0 && m[1] != vy;
                if (m[1] != vy) vy = 0;
                apply(box, m);
                top = Math.max(top, box[1]);
            }
            assertTrue(top < 1.3, "hopped " + top + " blocks up a " + angle + " degree face");
        }
    }

    @Test
    void restsInANarrowGapBetweenSteepFaces() {
        List<MoveSolver.Placed> gap = new ArrayList<>(ramp(70));
        Quaterniond q = new Quaterniond().rotateX(Math.toRadians(70));
        Vector3d c = q.transform(new Vector3d(0, 1, 0));
        gap.add(new MoveSolver.Placed(TiltedShape.of(
                List.<double[]>of(new double[]{-5, 0, -50, 5, 1, 50}), q, -c.x, -c.y, -c.z), 0, 0, 0));
        double[] box = at(0, 3, 0);
        double vy = 0;
        int grounded = 0;
        for (int t = 0; t < 100; t++) {
            vy = (vy - 0.08) * 0.98;
            double[] m = MoveSolver.solve(box, 0, vy, 0, 0.6, false, EMPTY, gap);
            boolean ground = m[1] != vy;
            if (ground) vy = 0;
            if (t >= 60 && ground) grounded++;
            apply(box, m);
            assertFalse(overlaps(gap, box));
        }
        assertEquals(40, grounded, "has to count as standing, or a player stuck here could never jump out");
    }

    private static boolean overlaps(List<MoveSolver.Placed> blocks, double[] b) {
        for (MoveSolver.Placed p : blocks) {
            if (p.shape().intersects((b[0] + b[3]) / 2 - p.x(), (b[1] + b[4]) / 2 - p.y(), (b[2] + b[5]) / 2 - p.z(),
                    (b[3] - b[0]) / 2, (b[4] - b[1]) / 2, (b[5] - b[2]) / 2)) return true;
        }
        return false;
    }

    @Test
    void slidesAlongDiagonalWalls() {
        Quaterniond q = new Quaterniond().rotateY(Math.toRadians(30));
        List<MoveSolver.Placed> wall = List.of(new MoveSolver.Placed(
                TiltedShape.of(List.<double[]>of(new double[]{-50, 0, 0, 50, 3, 1}), q, 0, 0, 0), 0, 0, 0));
        double[] box = at(0, 0, -2);
        for (int i = 0; i < 20; i++) apply(box, MoveSolver.solve(box, 0, -0.0784, 0.2, 0.6, true, floor(0), wall));
        double x = box[0], z = box[2];
        apply(box, MoveSolver.solve(box, 0, -0.0784, 0.2, 0.6, true, floor(0), wall));
        // Pushing 0.2 into a wall turned by 30 degrees leaves 0.2 * sin(30) along it.
        assertEquals(0.1, Math.hypot(box[0] - x, box[2] - z), 1e-4);
    }

    @Test
    void stepsOntoSlabsButNotBlocks() {
        for (double height : new double[]{0.0625, 0.5, 1}) {
            Quaterniond q = new Quaterniond().rotateY(Math.toRadians(20));
            List<MoveSolver.Placed> b = List.of(new MoveSolver.Placed(
                    TiltedShape.of(List.<double[]>of(new double[]{-2, 0, 0, 2, height, 4}), q, 0, 0, 0), 0, 0, 0));
            double[] box = at(0, 0, -1);
            for (int i = 0; i < 15; i++) apply(box, MoveSolver.solve(box, 0, -0.0784, 0.2, 0.6, true, floor(0), b));
            assertEquals(height > 0.6 ? 0 : height, box[1], 1e-6);
        }
    }

    @Test
    void walksAcrossSeamsWithoutCatching() {
        // A path of blocks all turned the same odd angle, laid end to end.
        Quaterniond q = new Quaterniond().rotateY(Math.toRadians(37));
        List<MoveSolver.Placed> path = new ArrayList<>();
        for (int i = -3; i < 30; i++) {
            Vector3d o = q.transform(new Vector3d(-0.5, -1, i));
            path.add(new MoveSolver.Placed(TiltedShape.of(List.of(SHAPES[0][0]), q, 0, 0, 0), o.x, o.y, o.z));
        }
        Vector3d dir = q.transform(new Vector3d(0, 0, 0.2));
        double[] box = at(0, 0, 0);
        for (int i = 0; i < 120; i++) {
            double[] m = MoveSolver.solve(box, dir.x, -0.0784, dir.z, 0.6, true, EMPTY, path);
            assertEquals(dir.x, m[0], 1e-9, "caught on a seam at step " + i);
            assertEquals(dir.z, m[2], 1e-9, "caught on a seam at step " + i);
            assertEquals(0, m[1], 1e-6);
            apply(box, m);
        }
    }

    @Test
    void neverEndsUpInsideAnything() {
        Random r = new Random(4);
        int moves = 0, stopped = 0;
        for (int world = 0; world < 300; world++) {
            List<MoveSolver.Placed> blocks = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                blocks.add(new MoveSolver.Placed(centred(SHAPES[r.nextInt(SHAPES.length)], randomLook(r)),
                        r.nextDouble() * 6 - 3, r.nextDouble() * 4, r.nextDouble() * 6 - 3));
            }
            double[] box = at(r.nextDouble() * 4 - 2, 5.5, r.nextDouble() * 4 - 2);
            double vy = 0, yaw = r.nextDouble() * 6.28;
            boolean ground = false;
            for (int t = 0; t < 400; t++) {
                if (r.nextInt(30) == 0) yaw = r.nextDouble() * 6.28;
                vy = (vy - 0.08) * 0.98;
                if (ground && r.nextInt(15) == 0) vy = 0.42;
                double mx = Math.sin(yaw) * 0.25, mz = Math.cos(yaw) * 0.25;
                double[] m = MoveSolver.solve(box, mx, vy, mz, 0.6, ground, floor(0), blocks);
                if (m[0] != mx || m[2] != mz) stopped++;
                ground = vy < 0 && m[1] != vy;
                if (m[1] != vy) vy = 0;
                apply(box, m);
                moves++;
                double cx = (box[0] + box[3]) / 2, cy = (box[1] + box[4]) / 2, cz = (box[2] + box[5]) / 2;
                assertTrue(box[1] >= -1e-9, "fell through the floor");
                for (MoveSolver.Placed p : blocks) {
                    assertFalse(p.shape().intersects(cx - p.x(), cy - p.y(), cz - p.z(), 0.3, 0.9, 0.3),
                            "inside a block after " + t + " ticks in world " + world);
                }
            }
        }
        System.out.printf("random play: %d moves, %d stopped by something, never inside a block%n", moves, stopped);
        assertTrue(stopped > 1000);
    }

    @Test
    void canLeaveABlockPlacedOnTopOfYou() {
        List<MoveSolver.Placed> b = List.of(new MoveSolver.Placed(centred(SHAPES[0], look(33, 21)), 0, 0.9, 0));
        double[] m = MoveSolver.solve(at(0, 0, 0), 0.2, 0, 0.1, 0.6, true, floor(0), b);
        assertEquals(0.2, m[0], 1e-9);
        assertEquals(0.1, m[2], 1e-9);
    }

    @Test
    void isFastEnough() {
        Random r = new Random(5);
        List<MoveSolver.Placed> blocks = new ArrayList<>();
        for (int i = 0; i < 30; i++) blocks.add(new MoveSolver.Placed(centred(SHAPES[i % 5], randomLook(r)),
                r.nextDouble() * 3 - 1.5, r.nextDouble() * 2, r.nextDouble() * 3 - 1.5));
        double[] box = at(0, 3, 0);
        long start = 0;
        int rounds = 60_000;
        double sum = 0;
        for (int i = -20_000; i < rounds; i++) {
            if (i == 0) start = System.nanoTime();
            sum += MoveSolver.solve(box, 0.1, -0.5 - (i & 7), 0.2, 0.6, true, EMPTY, blocks)[1];
        }
        double micros = (System.nanoTime() - start) / 1000.0 / rounds;
        System.out.printf("speed: %.1f microseconds per move with 30 tilted blocks touching (%.0f)%n", micros, sum);
        assertTrue(micros < 200);
    }
}
