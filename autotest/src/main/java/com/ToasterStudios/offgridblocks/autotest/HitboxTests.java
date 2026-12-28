package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.Box;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.ToasterStudios.offgridblocks.autotest.AutoTest.*;

/** Compares what the crosshair and the player's body really hit with where the block is drawn. */
final class HitboxTests {
    private static final double GROUND = -60;
    private static final Random RANDOM = new Random(26);

    static void run() throws Exception {
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.WHITE_CARPET,
                Blocks.OAK_DOOR, Blocks.CHEST, Blocks.CACTUS, Blocks.SUNFLOWER}) crosshair(b.getDefaultState());
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.WHITE_CARPET}) {
            walkInto(b.getDefaultState());
            standOn(b.getDefaultState());
        }
        flowers();
        beds();
        ramps();
        itemsLand();
        outlineLines();
        outlinePictures();
    }

    static OffGridBlockEntity spawn(BlockState state, Vec3d center, Quaternionf rotation) throws Exception {
        return server(() -> OffGridPlacement.spawnHeadless(level(), state, center.x, center.y, center.z, rotation, 0, 0));
    }

    private static String name(BlockState s) {
        return s.getBlock().getTranslationKey().replaceAll(".*\\.", "");
    }

    // -- crosshair --------------------------------------------------------------------

    private static void crosshair(BlockState state) throws Exception {
        clearBlocks();
        tp(0.5, GROUND + 12, 0.5, 0, 0);
        client(() -> { player().getAbilities().flying = true; player().sendAbilitiesUpdate(); return null; });
        int hits = 0, misses = 0, wrong = 0;
        double worst = 0;
        String example = "";
        for (int r = 0; r < 25; r++) {
            Quaternionf q = r == 0 ? new Quaternionf() : r < 10
                    ? OffGridPlacement.lookRotation(RANDOM.nextFloat() * 360, RANDOM.nextFloat() * 180 - 90)
                    : new Quaternionf(RANDOM.nextFloat() - .5f, RANDOM.nextFloat() - .5f, RANDOM.nextFloat() - .5f, RANDOM.nextFloat() - .5f).normalize();
            OffGridBlockEntity block = spawn(state, new Vec3d(0.5, GROUND + 13.6, 3.2), q);
            waitFor(40, () -> clientCopy(block) != null);
            Truth truth = truth(block);
            int id = block.getId();
            double[] result = client(() -> {
                double h = 0, m = 0, w = 0, max = 0;
                for (int i = 0; i < 80; i++) {
                    // Aim at a face of the block, often within a hair of its edge, on either side of it.
                    Box b = truth.boxes.get(RANDOM.nextInt(truth.boxes.size()));
                    double[] p = {spot(b.minX, b.maxX), spot(b.minY, b.maxY), spot(b.minZ, b.maxZ)};
                    int axis = RANDOM.nextInt(3);
                    p[axis] = RANDOM.nextBoolean() ? b.getMin(net.minecraft.util.math.Direction.Axis.values()[axis]) : b.getMax(net.minecraft.util.math.Direction.Axis.values()[axis]);
                    lookAt(truth.world(p[0], p[1], p[2]));
                    mc.gameRenderer.updateCrosshairTarget(1f);
                    Vec3d eye = player().getCameraPosVec(1f);
                    Vec3d end = eye.add(player().getRotationVec(1f).multiply(player().getEntityInteractionRange()));
                    Vec3d real = truth.clip(eye, end);
                    HitResult got = mc.crosshairTarget;
                    boolean on = got instanceof EntityHitResult e && e.getEntity().getId() == id;
                    if (real == null && !on) m++;
                    else if (real != null && on) {
                        h++;
                        max = Math.max(max, real.distanceTo(got.getPos()));
                    } else {
                        // A line passing within rounding error of an edge can go either way.
                        double near = nearMiss(truth, eye, end);
                        if (near > 1.0e-4) { w++; info("mismatch: drawn " + real + " crosshair " + (on ? got.getPos() : got.getType()) + " " + near); }
                    }
                }
                return new double[]{h, m, w, max};
            });
            hits += (int) result[0];
            misses += (int) result[1];
            wrong += (int) result[2];
            worst = Math.max(worst, result[3]);
            server(() -> { block.discardWithDisplay(); return null; });
            ticks(1);
        }
        check("crosshair-" + name(state), wrong == 0 && worst < 0.001 && hits > 200 && misses > 50,
                String.format("%d hits, %d near misses, %d wrong, worst error %.6f blocks", hits, misses, wrong, worst));
    }

    /** A place along an edge: usually just inside or just outside one end of it. */
    private static double spot(double min, double max) {
        double k = RANDOM.nextDouble();
        if (k < 0.4) return min + (max - min) * RANDOM.nextDouble();
        double off = (RANDOM.nextDouble() - 0.5) * 0.02;
        return (k < 0.7 ? min : max) + off;
    }

    /** How much the aim must change to agree: smallest sideways nudge that flips the result. */
    private static double nearMiss(Truth truth, Vec3d eye, Vec3d end) {
        boolean hit = truth.clip(eye, end) != null;
        for (double d = 1.0e-6; d < 0.1; d *= 3) {
            for (int i = 0; i < 24; i++) {
                Vec3d n = new Vec3d(RANDOM.nextGaussian(), RANDOM.nextGaussian(), RANDOM.nextGaussian()).normalize().multiply(d);
                if ((truth.clip(eye, end.add(n)) != null) != hit) return d;
            }
        }
        return 1;
    }

    /** Vanilla nudges flowers sideways per position, but the drawing doesn't, so the hitbox has to be centred. */
    private static void flowers() throws Exception {
        for (Block b : new Block[]{Blocks.POPPY, Blocks.SUNFLOWER, Blocks.SHORT_GRASS}) {
            clearBlocks();
            tp(0.5, GROUND, 0.5, 0, 0);
            OffGridBlockEntity e = spawn(b.getDefaultState(), new Vec3d(0.5, GROUND + 1.6, 3.2), OffGridPlacement.lookRotation(35, 25));
            waitFor(40, () -> clientCopy(e) != null);
            Vec3d c = client(() -> clientCopy(e).getOutlineVoxelShape().getBoundingBox().getCenter());
            double fit = FeatureTests.misfit(e);
            check("flower-" + name(b.getDefaultState()), Math.abs(c.x - 0.5) < 1.0e-6 && Math.abs(c.z - 0.5) < 1.0e-6 && fit < 0.001,
                    String.format("hitbox centred at %.4f, %.4f of the block, differs from the drawing by %.6f", c.x, c.z, fit));
        }
    }

    /** One drawing shows a whole bed: the far half is one block along -z of the same drawing. */
    private static void beds() throws Exception {
        for (double[] tilt : new double[][]{{0, 0}, {40, 20}, {110, -35}, {250, 65}}) {
            clearBlocks();
            tp(120.5, GROUND, 17.5, 0, 0);
            OffGridBlockEntity foot = FeatureTests.put(Blocks.RED_BED.getDefaultState(), new Vec3d(120.5, GROUND + 1.3, 20.5), new Vec3d(0, 1, 0), tilt[0], tilt[1]);
            bedAims(String.format("bed-%.0f/%.0f", tilt[0], tilt[1]), foot);
            if (tilt[0] == 40) screenshot("bed-tilted");
        }
    }

    static void bedAims(String name, OffGridBlockEntity foot) throws Exception {
        OffGridBlockEntity far = server(() -> (OffGridBlockEntity) level().getEntity(foot.getSiblingUuid()));
        Truth near = truth(foot);
        Truth other = near.beside(far.getRepresentedState(), 0, 0, -1);
        waitFor(40, () -> clientCopy(far) != null);
        client(() -> { player().getAbilities().flying = true; player().sendAbilitiesUpdate(); return null; });
        double[] n = client(() -> {
            double hits = 0, wrong = 0, worst = 0, farHits = 0, buried = 0;
            for (int i = 0; i < 400; i++) {
                Truth t = i % 2 == 0 ? near : other;
                Box b = t.boxes.get(RANDOM.nextInt(t.boxes.size()));
                lookAt(t.world(spot(b.minX, b.maxX), spot(b.minY, b.maxY), spot(b.minZ, b.maxZ)));
                mc.gameRenderer.updateCrosshairTarget(1f);
                Vec3d eye = player().getCameraPosVec(1f), end = eye.add(player().getRotationVec(1f).multiply(player().getEntityInteractionRange()));
                Vec3d a = near.clip(eye, end), c = other.clip(eye, end);
                Vec3d real = a == null ? c : c == null || a.squaredDistanceTo(eye) < c.squaredDistanceTo(eye) ? a : c;
                // A tilted bed can dip into the ground. What the ground hides can't be aimed at.
                HitResult ground = player().raycast(player().getEntityInteractionRange(), 1f, false);
                if (real != null && ground.getType() == HitResult.Type.BLOCK && ground.getPos().distanceTo(eye) < real.distanceTo(eye)) { real = null; buried++; }
                boolean on = mc.crosshairTarget instanceof EntityHitResult e && e.getEntity() instanceof OffGridBlockEntity;
                if (real != null && on) {
                    hits++;
                    if (real == c) farHits++;
                    worst = Math.max(worst, real.distanceTo(mc.crosshairTarget.getPos()));
                } else if ((real != null) != on && Math.min(nearMiss(near, eye, end), nearMiss(other, eye, end)) > 1.0e-4) wrong++;
            }
            return new double[]{hits, wrong, worst, farHits, buried};
        });
        check(name, n[1] == 0 && n[2] < 0.001 && n[3] > 40, String.format("%.0f hits (%.0f on the far half), %.0f hidden by the ground, %.0f wrong, worst error %.6f", n[0], n[3], n[4], n[1], n[2]));
        client(() -> { player().getAbilities().flying = false; player().sendAbilitiesUpdate(); return null; });
    }

    // -- walking ----------------------------------------------------------------------

    private static double[][] tilts() {
        return new double[][]{{0, 0}, {30, 0}, {45, 0}, {20, 20}, {70, 35}, {135, -45}, {200, 60}, {310, 80}};
    }

    /** Rest the drawn block's lowest corner on the ground. */
    private static OffGridBlockEntity onGround(BlockState state, double x, double z, Quaternionf q) throws Exception {
        OffGridBlockEntity probe = spawn(state, new Vec3d(x, GROUND + 5, z), q);
        double low = server(() -> probe.getBoundingBox().minY);
        server(() -> { probe.discardWithDisplay(); return null; });
        return spawn(state, new Vec3d(x, GROUND + 5 - (low - GROUND), z), q);
    }

    private static volatile double sunk;
    private static volatile String sunkAt;

    private static void watch(List<Truth> truths) {
        sunk = 0;
        sunkAt = "";
        everyTick = () -> {
            for (Truth t : truths) {
                double d = t.depth(player().getBoundingBox());
                if (d > sunk) { sunk = d; sunkAt = player().getPos() + " moving " + player().getVelocity(); }
            }
        };
    }

    private static void walkInto(BlockState state) throws Exception {
        int stopped = 0, over = 0, past = 0;
        double worstGap = 0, worstSunk = 0;
        List<String> problems = new ArrayList<>();
        client(() -> { player().getAbilities().flying = false; player().sendAbilitiesUpdate(); return null; });
        for (double[] tilt : tilts()) {
            clearBlocks();
            Quaternionf q = OffGridPlacement.lookRotation((float) tilt[0], (float) tilt[1]);
            OffGridBlockEntity block = onGround(state, 20.5, 20.5, q);
            Truth truth = truth(block);
            for (int side = 0; side < 4; side++) {
                double yaw = side * 90 + 0.01, a = Math.toRadians(yaw), across = (side - 1.5) * 0.3;
                double fx = -Math.sin(a), fz = Math.cos(a);
                tp(20.5 - fx * 2.6 + fz * across, GROUND, 20.5 - fz * 2.6 - fx * across, yaw, 0);
                Vec3d start = client(() -> player().getPos());
                watch(List.of(truth));
                press(mc.options.forwardKey, true);
                ticks(22);
                Vec3d before = client(() -> player().getPos());
                ticks(6);
                Vec3d after = client(() -> player().getPos());
                Box box = client(() -> player().getBoundingBox());
                press(mc.options.forwardKey, false);
                everyTick = null;
                String where = String.format("tilt %.0f/%.0f side %d", tilt[0], tilt[1], side);
                worstSunk = Math.max(worstSunk, sunk);
                if (sunk > 0.001) problems.add(where + " sank " + sunk + " at " + sunkAt);
                boolean halted = after.distanceTo(before) < 0.02;
                if (halted) {
                    double gap = truth.distance(box);
                    stopped++;
                    worstGap = Math.max(worstGap, gap);
                    if (gap > 0.005) problems.add(where + String.format(" stopped %.4f away from the block at %s", gap, after));
                } else if (after.distanceTo(start) > 3) past++;
                else over++;
                ticks(2);
            }
        }
        check("walk-" + name(state), problems.isEmpty(), String.format(
                "%d stopped at the surface (worst gap %.5f), %d still climbing or sliding, %d went past or over, deepest overlap %.4f %s",
                stopped, worstGap, over, past, worstSunk, problems));
    }

    private static void standOn(BlockState state) throws Exception {
        List<String> problems = new ArrayList<>();
        int stood = 0, slid = 0;
        double worstGap = 0;
        for (double[] tilt : tilts()) {
            clearBlocks();
            OffGridBlockEntity block = onGround(state, 40.5, 20.5, OffGridPlacement.lookRotation((float) tilt[0], (float) tilt[1]));
            Truth truth = truth(block);
            tp(40.5, GROUND + 3, 20.5, 0, 0);
            watch(List.of(truth));
            ticks(40);
            Vec3d a = client(() -> player().getPos());
            ticks(30);
            Vec3d b = client(() -> player().getPos());
            Box box = client(() -> player().getBoundingBox());
            boolean ground = client(() -> player().isOnGround());
            Vec3d onServer = server(() -> serverPlayer().getPos());
            int floating = server(() -> ((com.ToasterStudios.offgridblocks.autotest.mixin.FloatingTicksAccessor) serverPlayer().networkHandler).offgridtest$floatingTicks());
            everyTick = null;
            String where = String.format("tilt %.0f/%.0f", tilt[0], tilt[1]);
            double gap = truth.distance(box);
            if (sunk > 0.001) problems.add(where + " sank " + sunk + " at " + sunkAt);
            if (!ground) problems.add(where + " not on the ground at " + b);
            if (a.distanceTo(b) > 0.001) problems.add(where + " drifted " + a.distanceTo(b));
            if (b.distanceTo(onServer) > 0.01) problems.add(where + " server has the player at " + onServer);
            if (floating > 0) problems.add(where + " server thinks the player is flying");
            if (b.y > GROUND + 0.001) {
                // Prove the measuring itself works: a box nudged 0.05 up or down has to show it.
                if (truth.distance(box.offset(0, 0.05, 0)) < 0.005 || truth.depth(box.offset(0, -0.05, 0)) < 0.005) problems.add(where + " control failed");
                stood++;
                worstGap = Math.max(worstGap, gap);
                if (gap > 0.005) problems.add(where + String.format(" standing %.4f off the block", gap));
            } else slid++;
        }
        check("stand-" + name(state), problems.isEmpty(), String.format(
                "stood on %d of 8 tilts (worst gap %.5f), %d ended on the ground %s", stood, worstGap, slid, problems));
    }

    private static void ramps() throws Exception {
        for (int angle : new int[]{15, 30, 45, 55, 70}) {
            clearBlocks();
            double a = Math.toRadians(angle);
            // Pitching a block forward by -angle tips its top face up along +z. Lay six in a line.
            Quaternionf q = OffGridPlacement.lookRotation(0, -angle);
            List<Truth> truths = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                double along = i + 0.5, y = Math.sin(a) * along - Math.cos(a) * 0.5, z = Math.cos(a) * along + Math.sin(a) * 0.5;
                for (int x = -1; x <= 1; x++) {
                    OffGridBlockEntity e = spawn(Blocks.STONE.getDefaultState(), new Vec3d(60.5 + x, GROUND + y, 20.5 + z), q);
                    if (x == 0) truths.add(truth(e));
                }
            }
            tp(60.5, GROUND, 18.5, 0, 0);
            List<double[]> path = new java.util.concurrent.CopyOnWriteArrayList<>();
            watch(truths);
            Runnable watching = everyTick;
            everyTick = () -> { watching.run(); path.add(new double[]{player().getY(), player().getZ(), player().isOnGround() ? 1 : 0}); };
            press(mc.options.forwardKey, true);
            int t = 0;
            while (t++ < 60 && client(() -> player().getY()) < GROUND + Math.sin(a) * 4.5) ticks(1);
            press(mc.options.forwardKey, false);
            double top = client(() -> player().getY()) - GROUND;
            int hopsUp = 0, onSlope = 0;
            for (double[] p : path) if (p[0] > GROUND + 0.7) { onSlope++; if (p[2] == 0) hopsUp++; }
            if (angle == 45) { client(() -> { look(0, 30); return null; }); screenshot("ramp-45"); }
            path.clear();
            ticks(5);
            client(() -> { look(180, 0); return null; });
            press(mc.options.forwardKey, true);
            ticks(30);
            press(mc.options.forwardKey, false);
            everyTick = null;
            int hopsDown = 0, down = 0;
            for (double[] p : path) if (p[0] > GROUND + 0.7) { down++; if (p[2] == 0) hopsDown++; }
            String detail = String.format("climbed %.2f in %d ticks, airborne %d of %d ticks going up and %d of %d going down, deepest overlap %.4f %s",
                    top, t, hopsUp, onSlope, hopsDown, down, sunk, sunkAt);
            if (angle == 70) {
                check("ramp-70-is-a-wall", top < 0.7 && sunk <= 0.001, detail);
                // Holding jump against it must not climb it either. A plain jump is 1.25 high.
                tp(60.5, GROUND, 18.5, 0, 0);
                watch(truths);
                Runnable watchingJumps = everyTick;
                double[] high = {0};
                everyTick = () -> { watchingJumps.run(); high[0] = Math.max(high[0], player().getY() - GROUND); };
                press(mc.options.forwardKey, true);
                press(mc.options.jumpKey, true);
                ticks(120);
                press(mc.options.jumpKey, false);
                press(mc.options.forwardKey, false);
                ticks(30);
                everyTick = null;
                double end = client(() -> player().getY()) - GROUND;
                check("ramp-70-cannot-be-hopped-up", high[0] > 1 && high[0] < 1.3 && end < 0.001 && sunk <= 0.001,
                        String.format("120 ticks of jumping at it got %.2f high and ended %.3f above the ground, deepest overlap %.4f %s", high[0], end, sunk, sunkAt));
            }
            else check("ramp-" + angle, top > Math.sin(a) * 4 && hopsUp + hopsDown <= 1 && sunk <= 0.001, detail);
        }
    }

    private static void itemsLand() throws Exception {
        clearBlocks();
        tp(80.5, GROUND, 14.5, 0, 20);
        OffGridBlockEntity block = onGround(Blocks.STONE.getDefaultState(), 80.5, 20.5, OffGridPlacement.lookRotation(35, 25));
        Truth truth = truth(block);
        double top = server(() -> block.getBoundingBox().maxY);
        ItemEntity item = server(() -> {
            ItemEntity e = new ItemEntity(level(), 80.5, top + 1, 20.5, new ItemStack(Items.DIAMOND), 0, 0, 0);
            level().spawnEntity(e);
            return e;
        });
        ticks(60);
        Box box = server(item::getBoundingBox);
        double gap = truth.distance(box), depth = truth.depth(box);
        boolean above = box.minY > GROUND + 0.1;
        check("item-lands", depth <= 0.001 && (!above || gap < 0.01), String.format("item came to rest at %s, %.5f from the block, overlap %.4f", box.getCenter(), gap, depth));
    }

    // -- outline ----------------------------------------------------------------------

    /** Catches the lines the game's own entity renderer emits for the aimed-at block and compares them with the drawing's edges. */
    private static void outlineLines() throws Exception {
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.WHITE_CARPET}) {
            double worst = 0, control = 1;
            int drawn = 0, unaimed = 0;
            boolean complete = true, aimed = true;
            for (double[] tilt : tilts()) {
                clearBlocks();
                tp(100.5, GROUND, 20.5, 0, 0);
                OffGridBlockEntity e = spawn(b.getDefaultState(), new Vec3d(100.5, GROUND + 1.5, 22.6), OffGridPlacement.lookRotation((float) tilt[0], (float) tilt[1]));
                Truth truth = truth(e);
                waitFor(40, () -> clientCopy(e) != null);
                List<Vec3d[]> edges = new ArrayList<>();
                truth.shape.forEachEdge((x0, y0, z0, x1, y1, z1) -> edges.add(new Vec3d[]{truth.world(x0, y0, z0), truth.world(x1, y1, z1)}));
                // Aim at the middle of a part, since the middle of the whole shape can be empty space.
                Vec3d target = truth.world(truth.boxes.getFirst().getCenter().x, truth.boxes.getFirst().getCenter().y, truth.boxes.getFirst().getCenter().z);
                client(() -> { lookAt(target); return null; });
                ticks(2);
                aimed &= client(() -> mc.crosshairTarget instanceof EntityHitResult h && h.getEntity().getId() == e.getId());
                List<Vec3d[]> lines = client(() -> rendered(clientCopy(e)));
                client(() -> { look(180, 0); return null; });
                ticks(2);
                unaimed += client(() -> rendered(clientCopy(e))).size();
                drawn += lines.size();
                complete &= lines.size() == edges.size() && !lines.isEmpty();
                worst = Math.max(worst, Math.max(furthest(lines, edges), furthest(edges, lines)));
                // Prove the measuring works: the same lines moved 0.05 must not match.
                List<Vec3d[]> moved = new ArrayList<>();
                for (Vec3d[] l : lines) moved.add(new Vec3d[]{l[0].add(0, 0.05, 0), l[1].add(0, 0.05, 0)});
                control = Math.min(control, furthest(moved, edges));
            }
            check("outline-" + name(b.getDefaultState()), aimed && complete && unaimed == 0 && worst < 0.001 && control > 0.005, String.format(
                    "%d lines over 8 tilts, every edge drawn once: %s, worst distance from the drawn edge %.6f, always aimed: %s, lines when looking away %d, control %.4f",
                    drawn, complete, worst, aimed, unaimed, control));
        }
    }

    /** Lines in world space, as the entity render dispatcher draws them. */
    private static List<Vec3d[]> rendered(OffGridBlockEntity e) {
        // The mod decides here whether the block is the one aimed at. It ignores the frustum.
        if (!mc.getEntityRenderDispatcher().shouldRender(e, null, 0, 0, 0)) return List.of();
        List<Vec3d> points = new ArrayList<>();
        net.minecraft.client.render.VertexConsumer catcher = new net.minecraft.client.render.VertexConsumer() {
            @Override public net.minecraft.client.render.VertexConsumer vertex(float x, float y, float z) { points.add(new Vec3d(x, y, z).add(e.getPos())); return this; }
            @Override public net.minecraft.client.render.VertexConsumer color(int r, int g, int b, int a) { return this; }
            @Override public net.minecraft.client.render.VertexConsumer texture(float u, float v) { return this; }
            @Override public net.minecraft.client.render.VertexConsumer overlay(int u, int v) { return this; }
            @Override public net.minecraft.client.render.VertexConsumer light(int u, int v) { return this; }
            @Override public net.minecraft.client.render.VertexConsumer normal(float x, float y, float z) { return this; }
        };
        mc.getEntityRenderDispatcher().render(e, 0, 0, 0, 0, 1f, new net.minecraft.client.util.math.MatrixStack(),
                layer -> catcher, 0xF000F0);
        List<Vec3d[]> lines = new ArrayList<>();
        for (int i = 0; i + 1 < points.size(); i += 2) lines.add(new Vec3d[]{points.get(i), points.get(i + 1)});
        return lines;
    }

    /** The worst mismatch when each line in {@code a} is paired with its closest line in {@code b}, ends in either order. */
    private static double furthest(List<Vec3d[]> a, List<Vec3d[]> b) {
        double worst = 0;
        for (Vec3d[] l : a) {
            double best = Double.MAX_VALUE;
            for (Vec3d[] m : b) best = Math.min(best, Math.min(
                    Math.max(l[0].distanceTo(m[0]), l[1].distanceTo(m[1])), Math.max(l[0].distanceTo(m[1]), l[1].distanceTo(m[0]))));
            worst = Math.max(worst, best);
        }
        return worst;
    }

    // -- pictures ---------------------------------------------------------------------

    private static void outlinePictures() throws Exception {
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.WHITE_CARPET}) {
            clearBlocks();
            tp(100.5, GROUND, 20.5, 0, 0);
            OffGridBlockEntity e = spawn(b.getDefaultState(), new Vec3d(100.5, GROUND + 1.5, 22.6), OffGridPlacement.lookRotation(35, 25));
            truth(e);
            Vec3d c = server(e::getBlockCenter);
            client(() -> { lookAt(c); return null; });
            screenshot("outline-" + name(b.getDefaultState()));
            boolean aimed = client(() -> mc.crosshairTarget instanceof EntityHitResult h && h.getEntity().getId() == e.getId());
            info("outline picture of " + name(b.getDefaultState()) + ", aimed at it: " + aimed);
        }
    }
}
