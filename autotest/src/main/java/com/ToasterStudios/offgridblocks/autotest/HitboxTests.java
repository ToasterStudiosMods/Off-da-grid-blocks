package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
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
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.CARPET.white(),
                Blocks.OAK_DOOR, Blocks.CHEST, Blocks.CACTUS}) crosshair(b.defaultBlockState());
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.CARPET.white()}) {
            walkInto(b.defaultBlockState());
            standOn(b.defaultBlockState());
        }
        ramps();
        itemsLand();
        outlinePictures();
    }

    static OffGridBlockEntity spawn(BlockState state, Vec3 center, Quaternionf rotation) throws Exception {
        return server(() -> OffGridPlacement.spawnHeadless(level(), state, center.x, center.y, center.z, rotation, 0, 0));
    }

    private static String name(BlockState s) {
        return s.getBlock().getDescriptionId().replaceAll(".*\\.", "");
    }

    // -- crosshair --------------------------------------------------------------------

    private static void crosshair(BlockState state) throws Exception {
        clearBlocks();
        tp(0.5, GROUND + 12, 0.5, 0, 0);
        client(() -> { player().getAbilities().flying = true; player().onUpdateAbilities(); return null; });
        int hits = 0, misses = 0, wrong = 0;
        double worst = 0;
        String example = "";
        for (int r = 0; r < 25; r++) {
            Quaternionf q = r == 0 ? new Quaternionf() : r < 10
                    ? OffGridPlacement.lookRotation(RANDOM.nextFloat() * 360, RANDOM.nextFloat() * 180 - 90)
                    : new Quaternionf(RANDOM.nextFloat() - .5f, RANDOM.nextFloat() - .5f, RANDOM.nextFloat() - .5f, RANDOM.nextFloat() - .5f).normalize();
            OffGridBlockEntity block = spawn(state, new Vec3(0.5, GROUND + 13.6, 3.2), q);
            waitFor(40, () -> clientCopy(block) != null);
            Truth truth = truth(block);
            int id = block.getId();
            double[] result = client(() -> {
                double h = 0, m = 0, w = 0, max = 0;
                for (int i = 0; i < 80; i++) {
                    // Aim at a face of the block, often within a hair of its edge, on either side of it.
                    AABB b = truth.boxes.get(RANDOM.nextInt(truth.boxes.size()));
                    double[] p = {spot(b.minX, b.maxX), spot(b.minY, b.maxY), spot(b.minZ, b.maxZ)};
                    int axis = RANDOM.nextInt(3);
                    p[axis] = RANDOM.nextBoolean() ? b.min(net.minecraft.core.Direction.Axis.values()[axis]) : b.max(net.minecraft.core.Direction.Axis.values()[axis]);
                    lookAt(truth.world(p[0], p[1], p[2]));
                    ((Hooks) mc).offgridtest$pick();
                    Vec3 eye = player().getEyePosition(1f);
                    Vec3 end = eye.add(player().getViewVector(1f).scale(player().entityInteractionRange()));
                    Vec3 real = truth.clip(eye, end);
                    HitResult got = mc.hitResult;
                    boolean on = got instanceof EntityHitResult e && e.getEntity().getId() == id;
                    if (real == null && !on) m++;
                    else if (real != null && on) {
                        h++;
                        max = Math.max(max, real.distanceTo(got.getLocation()));
                    } else {
                        // A line passing within rounding error of an edge can go either way.
                        double near = nearMiss(truth, eye, end);
                        if (near > 1.0e-4) { w++; info("mismatch: drawn " + real + " crosshair " + (on ? got.getLocation() : got.getType()) + " " + near); }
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
    private static double nearMiss(Truth truth, Vec3 eye, Vec3 end) {
        boolean hit = truth.clip(eye, end) != null;
        for (double d = 1.0e-6; d < 0.1; d *= 3) {
            for (int i = 0; i < 24; i++) {
                Vec3 n = new Vec3(RANDOM.nextGaussian(), RANDOM.nextGaussian(), RANDOM.nextGaussian()).normalize().scale(d);
                if ((truth.clip(eye, end.add(n)) != null) != hit) return d;
            }
        }
        return 1;
    }

    // -- walking ----------------------------------------------------------------------

    private static double[][] tilts() {
        return new double[][]{{0, 0}, {30, 0}, {45, 0}, {20, 20}, {70, 35}, {135, -45}, {200, 60}, {310, 80}};
    }

    /** Rest the drawn block's lowest corner on the ground. */
    private static OffGridBlockEntity onGround(BlockState state, double x, double z, Quaternionf q) throws Exception {
        OffGridBlockEntity probe = spawn(state, new Vec3(x, GROUND + 5, z), q);
        double low = server(() -> probe.getBoundingBox().minY);
        server(() -> { probe.discardWithDisplay(); return null; });
        return spawn(state, new Vec3(x, GROUND + 5 - (low - GROUND), z), q);
    }

    private static volatile double sunk;
    private static volatile String sunkAt;

    private static void watch(List<Truth> truths) {
        sunk = 0;
        sunkAt = "";
        everyTick = () -> {
            for (Truth t : truths) {
                double d = t.depth(player().getBoundingBox());
                if (d > sunk) { sunk = d; sunkAt = player().position() + " moving " + player().getDeltaMovement(); }
            }
        };
    }

    private static void walkInto(BlockState state) throws Exception {
        int stopped = 0, over = 0, past = 0;
        double worstGap = 0, worstSunk = 0;
        List<String> problems = new ArrayList<>();
        client(() -> { player().getAbilities().flying = false; player().onUpdateAbilities(); return null; });
        for (double[] tilt : tilts()) {
            clearBlocks();
            Quaternionf q = OffGridPlacement.lookRotation((float) tilt[0], (float) tilt[1]);
            OffGridBlockEntity block = onGround(state, 20.5, 20.5, q);
            Truth truth = truth(block);
            for (int side = 0; side < 4; side++) {
                double yaw = side * 90 + 0.01, a = Math.toRadians(yaw), across = (side - 1.5) * 0.3;
                double fx = -Math.sin(a), fz = Math.cos(a);
                tp(20.5 - fx * 2.6 + fz * across, GROUND, 20.5 - fz * 2.6 - fx * across, yaw, 0);
                Vec3 start = client(() -> player().position());
                watch(List.of(truth));
                press(mc.options.keyUp, true);
                ticks(22);
                Vec3 before = client(() -> player().position());
                ticks(6);
                Vec3 after = client(() -> player().position());
                AABB box = client(() -> player().getBoundingBox());
                press(mc.options.keyUp, false);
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
            Vec3 a = client(() -> player().position());
            ticks(30);
            Vec3 b = client(() -> player().position());
            AABB box = client(() -> player().getBoundingBox());
            boolean ground = client(() -> player().onGround());
            Vec3 onServer = server(() -> serverPlayer().position());
            int floating = server(() -> {
                var f = net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredField("aboveGroundTickCount");
                f.setAccessible(true);
                return f.getInt(serverPlayer().connection);
            });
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
                if (truth.distance(box.move(0, 0.05, 0)) < 0.005 || truth.depth(box.move(0, -0.05, 0)) < 0.005) problems.add(where + " control failed");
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
                    OffGridBlockEntity e = spawn(Blocks.STONE.defaultBlockState(), new Vec3(60.5 + x, GROUND + y, 20.5 + z), q);
                    if (x == 0) truths.add(truth(e));
                }
            }
            tp(60.5, GROUND, 18.5, 0, 0);
            List<double[]> path = new java.util.concurrent.CopyOnWriteArrayList<>();
            watch(truths);
            Runnable watching = everyTick;
            everyTick = () -> { watching.run(); path.add(new double[]{player().getY(), player().getZ(), player().onGround() ? 1 : 0}); };
            press(mc.options.keyUp, true);
            int t = 0;
            while (t++ < 60 && client(() -> player().getY()) < GROUND + Math.sin(a) * 4.5) ticks(1);
            press(mc.options.keyUp, false);
            double top = client(() -> player().getY()) - GROUND;
            int hopsUp = 0, onSlope = 0;
            for (double[] p : path) if (p[0] > GROUND + 0.7) { onSlope++; if (p[2] == 0) hopsUp++; }
            if (angle == 45) { client(() -> { look(0, 30); return null; }); screenshot("ramp-45"); }
            path.clear();
            ticks(5);
            client(() -> { look(180, 0); return null; });
            press(mc.options.keyUp, true);
            ticks(30);
            press(mc.options.keyUp, false);
            everyTick = null;
            int hopsDown = 0, down = 0;
            for (double[] p : path) if (p[0] > GROUND + 0.7) { down++; if (p[2] == 0) hopsDown++; }
            String detail = String.format("climbed %.2f in %d ticks, airborne %d of %d ticks going up and %d of %d going down, deepest overlap %.4f %s",
                    top, t, hopsUp, onSlope, hopsDown, down, sunk, sunkAt);
            if (angle == 70) check("ramp-70-is-a-wall", top < 0.7 && sunk <= 0.001, detail);
            else check("ramp-" + angle, top > Math.sin(a) * 4 && hopsUp + hopsDown <= 1 && sunk <= 0.001, detail);
        }
    }

    private static void itemsLand() throws Exception {
        clearBlocks();
        tp(80.5, GROUND, 14.5, 0, 20);
        OffGridBlockEntity block = onGround(Blocks.STONE.defaultBlockState(), 80.5, 20.5, OffGridPlacement.lookRotation(35, 25));
        Truth truth = truth(block);
        double top = server(() -> block.getBoundingBox().maxY);
        ItemEntity item = server(() -> {
            ItemEntity e = new ItemEntity(level(), 80.5, top + 1, 20.5, new ItemStack(Items.DIAMOND), 0, 0, 0);
            level().addFreshEntity(e);
            return e;
        });
        ticks(60);
        AABB box = server(item::getBoundingBox);
        double gap = truth.distance(box), depth = truth.depth(box);
        boolean above = box.minY > GROUND + 0.1;
        check("item-lands", depth <= 0.001 && (!above || gap < 0.01), String.format("item came to rest at %s, %.5f from the block, overlap %.4f", box.getBottomCenter(), gap, depth));
    }

    // -- pictures ---------------------------------------------------------------------

    private static void outlinePictures() throws Exception {
        for (Block b : new Block[]{Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.CARPET.white()}) {
            clearBlocks();
            tp(100.5, GROUND, 20.5, 0, 0);
            OffGridBlockEntity e = spawn(b.defaultBlockState(), new Vec3(100.5, GROUND + 1.5, 22.6), OffGridPlacement.lookRotation(35, 25));
            truth(e);
            Vec3 c = server(e::getBlockCenter);
            client(() -> { lookAt(c); return null; });
            screenshot("outline-" + name(b.defaultBlockState()));
            boolean aimed = client(() -> mc.hitResult instanceof EntityHitResult h && h.getEntity().getId() == e.getId());
            info("outline picture of " + name(b.defaultBlockState()) + ", aimed at it: " + aimed);
        }
    }
}
