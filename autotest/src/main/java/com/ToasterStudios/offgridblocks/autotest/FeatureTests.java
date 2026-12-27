package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.ToasterStudios.offgridblocks.autotest.AutoTest.*;

/** The mod's older features, used the way a player would: hold an item, look, click. */
final class FeatureTests {
    private static final double GROUND = -60;
    private static final Vec3 UP = new Vec3(0, 1, 0);

    private interface Test { void run() throws Exception; }

    static void run() throws Exception {
        test("place-stack-break", FeatureTests::placeStackBreak);
        test("menus", FeatureTests::menus);
        test("furnace", FeatureTests::furnace);
        test("doors", FeatureTests::doors);
        test("one-drop", FeatureTests::oneDrop);
        test("bed-cake", FeatureTests::bedAndCake);
        test("redstone", FeatureTests::redstone);
        test("observer", FeatureTests::observer);
        test("pistons", FeatureTests::pistons);
        test("rails", FeatureTests::rails);
        test("falling-light", FeatureTests::fallingAndLight);
        test("body", FeatureTests::body);
        test("arrow", FeatureTests::arrow);
        test("portal", FeatureTests::portal);
        test("speed", FeatureTests::speed);
        test("reload", FeatureTests::reload);
    }

    private static void test(String name, Test t) throws Exception {
        try {
            clearBlocks();
            mode(GameType.CREATIVE);
            hold(null);
            t.run();
        } catch (Throwable e) {
            LOG.error("OGTEST trace for {}", name, e);
            check(name, false, "threw " + e);
            everyTick = null;
            for (var k : new net.minecraft.client.KeyMapping[]{mc.options.keyUp, mc.options.keyShift}) press(k, false);
            client(() -> { if (mc.gui.screen() != null && mc.level != null) player().closeContainer(); return null; });
        }
    }

    // -- helpers ----------------------------------------------------------------------

    private static void mode(GameType type) throws Exception {
        server(() -> { serverPlayer().setGameMode(type); return null; });
        ticks(3);
        client(() -> { player().getAbilities().flying = false; player().onUpdateAbilities(); return null; });
    }

    private static void hold(Item item) throws Exception {
        server(() -> {
            serverPlayer().getInventory().clearContent();
            if (item != null) serverPlayer().getInventory().setSelectedItem(new ItemStack(item, Math.min(16, item.getDefaultMaxStackSize())));
            return null;
        });
        ticks(4);
    }

    private static int held() throws Exception {
        return server(() -> serverPlayer().getInventory().getSelectedItem().getCount());
    }

    private static List<OffGridBlockEntity> blocks() throws Exception {
        return server(() -> {
            List<OffGridBlockEntity> l = new ArrayList<>();
            for (Entity e : level().getAllEntities()) if (e instanceof OffGridBlockEntity b && !b.isRemoved()) l.add(b);
            l.sort(Comparator.comparingInt(Entity::getId));
            return l;
        });
    }

    private static List<ItemStack> drops() throws Exception {
        return server(() -> {
            List<ItemStack> l = new ArrayList<>();
            for (Entity e : level().getAllEntities()) if (e instanceof ItemEntity i && !i.isRemoved()) l.add(i.getItem());
            return l;
        });
    }

    private static void aim(Vec3 at) throws Exception {
        client(() -> { lookAt(at); return null; });
        ticks(3);
    }

    private static void use(Vec3 at) throws Exception {
        aim(at);
        click(mc.options.keyUse);
    }

    private static void attack(Vec3 at) throws Exception {
        aim(at);
        click(mc.options.keyAttack);
    }

    private static boolean aimedAt(OffGridBlockEntity b) throws Exception {
        return client(() -> mc.hitResult instanceof EntityHitResult h && h.getEntity().getId() == b.getId());
    }

    /** Place through the mod's own placement, with the player looking the given way. Bottom of the block on {@code at}. */
    private static OffGridBlockEntity put(Block block, Vec3 at, double yaw, double pitch) throws Exception {
        return put(block.defaultBlockState(), at, UP, yaw, pitch);
    }

    private static OffGridBlockEntity put(BlockState state, Vec3 at, Vec3 normal, double yaw, double pitch) throws Exception {
        List<OffGridBlockEntity> before = blocks();
        ticks(4);
        server(() -> {
            float y = serverPlayer().getYRot(), x = serverPlayer().getXRot();
            serverPlayer().setYRot((float) yaw);
            serverPlayer().setXRot((float) pitch);
            OffGridPlacement.place(level(), serverPlayer(), state, at, normal);
            serverPlayer().setYRot(y);
            serverPlayer().setXRot(x);
            return null;
        });
        ticks(3);
        for (OffGridBlockEntity b : blocks()) if (!before.contains(b)) return b;
        throw new IllegalStateException("nothing was placed for " + state);
    }

    private static Vec3 middle(OffGridBlockEntity b) throws Exception {
        return server(b::getBlockCenter);
    }

    private static BlockState state(OffGridBlockEntity b) throws Exception {
        return server(b::getRepresentedState);
    }

    /** Largest distance between where the block is drawn on the client and where its hitbox is, over its corners. */
    private static double misfit(OffGridBlockEntity b) throws Exception {
        Truth t = truth(b);
        return client(() -> {
            OffGridBlockEntity c = clientCopy(b);
            Quaternionf q = new Quaternionf(c.getBlockRotation());
            double worst = 0;
            for (int i = 0; i < 8; i++) {
                org.joml.Vector3f p = q.transform(new org.joml.Vector3f(i & 1, (i >> 1) & 1, (i >> 2) & 1)).add(new org.joml.Vector3f(c.getBlockOrigin()));
                worst = Math.max(worst, t.world(i & 1, (i >> 1) & 1, (i >> 2) & 1).distanceTo(c.position().add(p.x, p.y, p.z)));
            }
            return worst;
        });
    }

    private static void closeMenu() throws Exception {
        client(() -> { if (mc.gui.screen() != null) player().closeContainer(); return null; });
        ticks(4);
    }

    // -- tests ------------------------------------------------------------------------

    private static void placeStackBreak() throws Exception {
        mode(GameType.SURVIVAL);
        tp(0.5, GROUND, 200.5, 25, 0);
        hold(Items.STONE);
        use(new Vec3(-0.3, GROUND, 202.0));
        List<OffGridBlockEntity> l = blocks();
        if (!check("place", l.size() == 1 && held() == 15, l.size() + " block placed by a real click, " + held() + " of 16 left")) return;
        OffGridBlockEntity first = l.getFirst();
        check("place-fit", misfit(first) < 0.001, String.format("hitbox and drawing differ by %.6f", misfit(first)));

        // Click its tilted face: the next one has to sit flush on that face.
        int stacked = 0;
        String detail = "";
        OffGridBlockEntity last = first;
        for (int i = 0; i < 3; i++) {
            Vec3 c = middle(last);
            aim(c);
            boolean on = aimedAt(last);
            Vec3 hit = client(() -> mc.hitResult.getLocation());
            Vec3 normal = server(lastRef(last, hit));
            click(mc.options.keyUse);
            List<OffGridBlockEntity> now = blocks();
            if (now.size() != l.size() + 1) { detail += " click " + i + " (aimed at it: " + on + ") made " + (now.size() - l.size()); break; }
            now.removeAll(l);
            OffGridBlockEntity next = now.getFirst();
            double out = middle(next).subtract(hit).dot(normal);
            detail += String.format(" pushed out %.4f", out);
            if (on && Math.abs(out - 0.5) < 0.2) stacked++;
            l = blocks();
            last = next;
            tp(0.5, GROUND, 200.5 - 0.7 * (i + 1), 0, 0);
        }
        check("stacking", stacked == 3, stacked + " of 3 stacked on a tilted face;" + detail);
        screenshot("stacked");

        int before = blocks().size();
        attack(middle(last));
        ticks(5);
        int after = blocks().size();
        List<ItemStack> d = drops();
        int got = server(() -> serverPlayer().getInventory().countItem(Items.STONE));
        check("break", after == before - 1 && d.size() + (got > 12 ? 1 : 0) == 1, "one hit removed " + (before - after) + ", dropped " + d + ", stone held " + got);
    }

    private static java.util.concurrent.Callable<Vec3> lastRef(OffGridBlockEntity b, Vec3 hit) {
        return () -> b.surfaceNormal(hit);
    }

    private static void menus() throws Exception {
        for (Block b : new Block[]{Blocks.CRAFTING_TABLE, Blocks.CHEST, Blocks.FURNACE, Blocks.HOPPER, Blocks.DROPPER, Blocks.ANVIL, Blocks.BARREL}) {
            clearBlocks();
            tp(20.5, GROUND, 200.5, 0, 0);
            OffGridBlockEntity e = put(b, new Vec3(20.5, GROUND, 202.3), 30, 25);
            hold(null);
            use(middle(e));
            String opened = client(() -> player().containerMenu.getClass().getSimpleName());
            ticks(40);
            String still = client(() -> player().containerMenu.getClass().getSimpleName() + "/" + (mc.gui.screen() == null ? "no screen" : "screen open"));
            boolean ok = !client(() -> player().containerMenu instanceof InventoryMenu) && still.endsWith("screen open");
            if (b == Blocks.CHEST && ok) {
                server(() -> { serverPlayer().containerMenu.getSlot(0).set(new ItemStack(Items.DIAMOND, 5)); return null; });
                ticks(3);
                screenshot("chest-open");
            }
            closeMenu();
            check("menu-" + b.getDescriptionId().replaceAll(".*\\.", ""), ok, "opened " + opened + ", 2 seconds later " + still);
            if (b == Blocks.CHEST) {
                int in = server(() -> ((Container) level().getBlockEntity(e.getShadowPos())).getItem(0).getCount());
                mode(GameType.SURVIVAL);
                attack(middle(e));
                ticks(3);
                String d = drops() + server(() -> serverPlayer().getInventory().countItem(Items.DIAMOND) + " diamond picked up");
                check("chest-contents", in == 5 && (d.contains("5 minecraft:diamond") || d.contains("5 diamond")) && d.contains("chest"), "kept " + in + " of 5 diamonds, broke into " + d);
                mode(GameType.CREATIVE);
            }
        }
    }

    private static void furnace() throws Exception {
        tp(40.5, GROUND, 200.5, 0, 0);
        OffGridBlockEntity e = put(Blocks.FURNACE, new Vec3(40.5, GROUND, 202.3), 30, 25);
        server(() -> {
            Container c = (Container) level().getBlockEntity(e.getShadowPos());
            c.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            c.setItem(1, new ItemStack(Items.COAL, 1));
            return null;
        });
        ticks(30);
        boolean lit = state(e).getValue(BlockStateProperties.LIT);
        ticks(200);
        String out = server(() -> ((Container) level().getBlockEntity(e.getShadowPos())).getItem(2).toString());
        check("furnace", lit && out.contains("iron_ingot"), "looked lit: " + lit + ", made " + out);
    }

    private static void doors() throws Exception {
        tp(60.5, GROUND, 200.5, 0, 0);
        put(Blocks.OAK_DOOR, new Vec3(60.5, GROUND + 0.1, 202.0), 15, 20);
        List<OffGridBlockEntity> l = blocks();
        if (!check("door-place", l.size() == 2, l.size() + " halves")) return;
        screenshot("door-closed");
        use(middle(l.getFirst()));
        ticks(5);
        List<Boolean> open = new ArrayList<>();
        double fit = 0;
        for (OffGridBlockEntity b : blocks()) { open.add(state(b).getValue(BlockStateProperties.OPEN)); fit = Math.max(fit, misfit(b)); }
        screenshot("door-open");
        check("door-opens", open.equals(List.of(true, true)), "halves open: " + open);
        check("door-fit", fit < 0.001, String.format("open door: hitbox and drawing differ by %.6f", fit));
        for (OffGridBlockEntity b : blocks()) { use(middle(b)); break; }
        ticks(5);
        open.clear();
        for (OffGridBlockEntity b : blocks()) open.add(state(b).getValue(BlockStateProperties.OPEN));
        check("door-closes", open.equals(List.of(false, false)), "halves open: " + open);
    }

    private static void oneDrop() throws Exception {
        mode(GameType.SURVIVAL);
        for (Block b : new Block[]{Blocks.OAK_DOOR, Blocks.BED.red(), Blocks.OAK_STAIRS}) {
            clearBlocks();
            tp(80.5, GROUND, 200.5, 0, 0);
            OffGridBlockEntity e = put(b, new Vec3(80.5, GROUND + 0.1, 202.2), 15, 20);
            int halves = blocks().size();
            if (b == Blocks.BED.red()) { aim(middle(blocks().getLast())); screenshot("bed"); }
            attack(middle(e));
            ticks(3);
            List<ItemStack> d = drops();
            int count = d.stream().mapToInt(ItemStack::getCount).sum();
            check("drop-" + b.getDescriptionId(), blocks().isEmpty() && count == 1, halves + " part(s), after one hit " + blocks().size() + " left, dropped " + d);
        }
    }

    private static void bedAndCake() throws Exception {
        tp(100.5, GROUND, 200.5, 0, 0);
        OffGridBlockEntity bed = put(Blocks.BED.red(), new Vec3(100.5, GROUND + 0.1, 202.2), 15, 20);
        command("time set midnight");
        ticks(5);
        long night = server(() -> level().getDefaultClockTime());
        use(middle(bed));
        ticks(5);
        long day = server(() -> level().getDefaultClockTime());
        check("bed-sleep", day > night && day % 24000 < 1000, "clock went from " + night + " to " + day);
        command("time set noon");
        clearBlocks();
        mode(GameType.SURVIVAL);
        OffGridBlockEntity cake = put(Blocks.CAKE, new Vec3(100.5, GROUND, 202.2), 15, 20);
        use(middle(cake));
        ticks(3);
        int bites = state(cake).getValue(CakeBlock.BITES);
        double fit = misfit(cake);
        for (int i = 0; i < 6; i++) use(middle(cake));
        ticks(12);
        check("cake", bites == 1 && blocks().isEmpty(), "1 bite after a click, then " + blocks().size() + " left after 7");
        check("cake-fit", fit < 0.001, String.format("bitten cake: hitbox and drawing differ by %.6f", fit));
    }

    private static void redstone() throws Exception {
        for (Block between : new Block[]{Blocks.REDSTONE_WIRE, Blocks.REPEATER, Blocks.COMPARATOR}) {
            boolean worked = false;
            String detail = "";
            // A repeater only passes the signal one way, so try it both ways round.
            for (double yaw : new double[]{-80, 100}) {
                clearBlocks();
                ticks(5);
                tp(122.5, GROUND, 198.0, 0, 0);
                put(Blocks.REDSTONE_LAMP, new Vec3(124.5, GROUND, 200.5), 10, 8);
                put(Blocks.REDSTONE_WIRE, new Vec3(123.5, GROUND, 200.5), 10, 8);
                put(between, new Vec3(122.5, GROUND, 200.5), yaw, 8);
                put(Blocks.REDSTONE_WIRE, new Vec3(121.5, GROUND, 200.5), 10, 8);
                OffGridBlockEntity lever = put(Blocks.LEVER.defaultBlockState()
                        .setValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR),
                        new Vec3(120.5, GROUND, 200.5), UP, 10, 8);
                OffGridBlockEntity lamp = blocks().getFirst();
                tp(120.5, GROUND, 198.5, 0, 0);
                use(middle(lever));
                ticks(10);
                boolean on = state(lamp).getValue(BlockStateProperties.LIT);
                if (on && between == Blocks.REDSTONE_WIRE) screenshot("redstone-on");
                use(middle(lever));
                ticks(10);
                boolean off = !state(lamp).getValue(BlockStateProperties.LIT);
                detail += String.format(" [facing %.0f: lamp on %s, then off %s, %d parts]", yaw, on, off, blocks().size());
                worked |= on && off;
            }
            check("redstone-" + between.getDescriptionId().replaceAll(".*\\.", ""), worked, "lever, dust, lamp:" + detail);
        }
        clearBlocks();
        OffGridBlockEntity button = put(Blocks.STONE_BUTTON.defaultBlockState()
                .setValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR), new Vec3(120.5, GROUND, 200.5), UP, 10, 8);
        OffGridBlockEntity lamp = put(Blocks.REDSTONE_LAMP, new Vec3(121.5, GROUND, 200.5), 10, 8);
        use(middle(button));
        boolean on = state(lamp).getValue(BlockStateProperties.LIT);
        ticks(40);
        check("button", on && !state(lamp).getValue(BlockStateProperties.LIT), "lamp lit on press: " + on + ", went out by itself: " + !state(lamp).getValue(BlockStateProperties.LIT));
    }

    private static void observer() throws Exception {
        tp(140.5, GROUND, 198.0, 0, 0);
        OffGridBlockEntity obs = put(Blocks.OBSERVER, new Vec3(140.5, GROUND, 200.5), 0, 10);
        Vec3 eye = server(obs::getObserverFacing);
        Vec3 front = middle(obs).add(eye);
        boolean[] pulsed = {false};
        List<OffGridBlockEntity> one = List.of(obs);
        everyTick = () -> { if (one.getFirst().getRepresentedState().getValue(BlockStateProperties.POWERED)) pulsed[0] = true; };
        ticks(10);
        boolean early = pulsed[0];
        OffGridBlockEntity stone = put(Blocks.STONE.defaultBlockState(), front.add(0, -0.5, 0), UP, 0, 10);
        ticks(8);
        boolean placed = pulsed[0];
        pulsed[0] = false;
        ticks(5);
        tp(142.5, GROUND, 200.9, 90, 0);
        attack(middle(stone));
        ticks(8);
        boolean broke = pulsed[0];
        everyTick = null;
        check("observer", !early && placed && broke, "pulsed when a block was placed: " + placed + ", broken: " + broke + ", on its own: " + early);
    }

    private static void pistons() throws Exception {
        for (double[] dir : new double[][]{{0, 0}, {35, -20}, {110, -50}}) {
            clearBlocks();
            tp(160.5, GROUND, 194.0, 0, 0);
            double yaw = Math.toRadians(dir[0]), pitch = Math.toRadians(dir[1]);
            Vec3 look = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
            Vec3 half = new Vec3(0, 0.5, 0), at = new Vec3(160.5, GROUND + 2.5, 200.5);
            OffGridBlockEntity piston = put(Blocks.STICKY_PISTON.defaultBlockState(), at.subtract(half), UP, dir[0], dir[1]);
            OffGridBlockEntity slime = put(Blocks.SLIME_BLOCK.defaultBlockState(), at.add(look).subtract(half), UP, dir[0], dir[1]);
            OffGridBlockEntity top = put(Blocks.OAK_STAIRS.defaultBlockState(), at.add(look).add(0, 1, 0).subtract(half), UP, dir[0], dir[1]);
            Vec3 s0 = middle(slime), t0 = middle(top);
            OffGridBlockEntity power = put(Blocks.REDSTONE_BLOCK.defaultBlockState(), at.subtract(look).subtract(half), UP, dir[0], dir[1]);
            ticks(20);
            Vec3 s1 = middle(slime), t1 = middle(top);
            double fit = Math.max(misfit(slime), misfit(top));
            if (dir[0] == 35) { aim(at); screenshot("piston-out"); }
            server(() -> { power.discardWithDisplay(); return null; });
            ticks(20);
            Vec3 s2 = middle(slime), t2 = middle(top);
            fit = Math.max(fit, Math.max(misfit(slime), misfit(top)));
            double pushed = s1.subtract(s0).dot(look);
            check(String.format("piston-%.0f/%.0f", dir[0], dir[1]),
                    Math.abs(pushed - 0.85) < 0.01 && t1.distanceTo(t0) > 0.8 && s2.distanceTo(s0) < 0.01 && t2.distanceTo(t0) < 0.01 && blocks().size() == 3,
                    String.format("pushed slime %.2f and the block stuck to it %.2f, pulled back to within %.3f and %.3f, %d blocks left",
                            pushed, t1.distanceTo(t0), s2.distanceTo(s0), t2.distanceTo(t0), blocks().size()));
            check(String.format("piston-fit-%.0f/%.0f", dir[0], dir[1]), fit < 0.001, String.format("after moving, hitbox and drawing differ by %.6f", fit));
        }
        clearBlocks();
        Vec3 at = new Vec3(160.5, GROUND + 2, 200.5);
        put(Blocks.PISTON.defaultBlockState(), at, UP, 0, 0);
        OffGridBlockEntity obsidian = put(Blocks.OBSIDIAN.defaultBlockState(), at.add(0, 0, 1), UP, 0, 0);
        Vec3 before = middle(obsidian);
        put(Blocks.REDSTONE_BLOCK.defaultBlockState(), at.add(0, 0, -1), UP, 0, 0);
        ticks(15);
        check("piston-obsidian", middle(obsidian).distanceTo(before) < 1.0e-6, String.format("obsidian moved %.3f", middle(obsidian).distanceTo(before)));
        clearBlocks();
        // Lever-powered through dust.
        OffGridBlockEntity piston = put(Blocks.PISTON.defaultBlockState(), new Vec3(163.5, GROUND, 200.5), UP, -90, 0);
        put(Blocks.REDSTONE_WIRE, new Vec3(162.5, GROUND, 200.5), 5, 5);
        OffGridBlockEntity lever = put(Blocks.LEVER.defaultBlockState()
                .setValue(BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR), new Vec3(161.5, GROUND, 200.5), UP, 5, 5);
        tp(161.5, GROUND, 198.5, 0, 0);
        int n = blocks().size();
        use(middle(lever));
        ticks(12);
        int out = blocks().size();
        use(middle(lever));
        ticks(15);
        check("piston-lever", out == n + 1 && blocks().size() == n, "head appeared: " + (out - n) + ", still there after switching off: " + (blocks().size() - n));
    }

    private static void rails() throws Exception {
        tp(180.5, GROUND, 199.0, 0, 0);
        List<Vec3> track = new ArrayList<>();
        for (int i = 0; i < 8; i++) track.add(new Vec3(180.5, GROUND, 201.5 + i));
        for (int i = 1; i <= 6; i++) {
            double a = Math.min(90, i * 18) * Math.PI / 180;
            Vec3 l = track.getLast();
            track.add(l.add(Math.sin(a), 0, Math.cos(a)));
        }
        OffGridBlockEntity first = null;
        for (Vec3 v : track) {
            OffGridBlockEntity r = put(Blocks.RAIL, v, 0, 5);
            if (first == null) first = r;
        }
        hold(Items.MINECART);
        use(middle(first));
        AbstractMinecart cart = server(() -> {
            for (Entity e : level().getAllEntities()) if (e instanceof AbstractMinecart m) return m;
            return null;
        });
        if (!check("rail-minecart", cart != null, "minecart item on a rail made a minecart: " + (cart != null))) return;
        hold(null);
        use(server(() -> cart.getBoundingBox().getCenter()));
        boolean riding = client(() -> player().isPassenger());
        client(() -> { look(0, 10); return null; });
        double off = 0, far = 0;
        for (int i = 0; i < 60; i++) {
            ticks(2);
            Vec3 p = server(cart::position);
            double near = Double.MAX_VALUE;
            for (int k = 0; k + 1 < track.size(); k++) near = Math.min(near, toSegment(p, track.get(k), track.get(k + 1)));
            off = Math.max(off, near);
            far = Math.max(far, p.distanceTo(track.getFirst()));
            if (i == 20) screenshot("minecart");
            if (p.distanceTo(track.getLast()) < 1) break;
        }
        Vec3 p = server(cart::position);
        check("rail-ride", riding && p.distanceTo(track.getLast()) < 1.5, String.format("riding: %s, went %.1f blocks through a curve, at most %.2f off the track, ended %.2f from the last rail", riding, far, off, p.distanceTo(track.getLast())));
        press(mc.options.keyShift, true);
        ticks(5);
        press(mc.options.keyShift, false);
        ticks(3);
    }

    private static double toSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a), ap = new Vec3(p.x - a.x, 0, p.z - a.z);
        double t = Math.clamp(ap.dot(ab) / ab.lengthSqr(), 0, 1);
        return ap.subtract(ab.scale(t)).length();
    }

    private static void fallingAndLight() throws Exception {
        tp(200.5, GROUND, 199.0, 0, 0);
        for (Block b : new Block[]{Blocks.SAND, Blocks.GRAVEL, Blocks.ANVIL}) {
            clearBlocks();
            OffGridBlockEntity e = put(b, new Vec3(200.5, GROUND + 2, 202.5), 30, 25);
            Vec3 a = middle(e);
            ticks(40);
            int falling = server(() -> { int n = 0; for (Entity x : level().getAllEntities()) if (x instanceof net.minecraft.world.entity.item.FallingBlockEntity) n++; return n; });
            check("floats-" + b.getDescriptionId().replaceAll(".*\\.", ""), blocks().size() == 1 && middle(e).distanceTo(a) < 1.0e-6 && falling == 0, "stayed put, falling copies: " + falling);
        }
        clearBlocks();
        OffGridBlockEntity glow = put(Blocks.GLOWSTONE, new Vec3(200.5, GROUND, 202.5), 30, 25);
        ticks(10);
        BlockPos near = BlockPos.containing(200.5, GROUND + 0.5, 200.5);
        int lit = client(() -> mc.level.getBrightness(LightLayer.BLOCK, near));
        server(() -> { glow.discardWithDisplay(); return null; });
        ticks(20);
        int dark = client(() -> mc.level.getBrightness(LightLayer.BLOCK, near));
        check("light", lit >= 10 && dark == 0, "block light 2 blocks away " + lit + ", after removing it " + dark);
    }

    private static void body() throws Exception {
        // Sneak towards every edge of a tilted block high up.
        OffGridBlockEntity high = put(Blocks.STONE, new Vec3(220.5, GROUND + 5, 200.5), 30, 12);
        int kept = 0;
        String detail = "";
        for (int side = 0; side < 8; side++) {
            Vec3 c = middle(high);
            tp(c.x, server(() -> high.getBoundingBox().maxY), c.z, side * 45 + 20, 0);
            ticks(8);
            press(mc.options.keyShift, true);
            ticks(4);
            press(mc.options.keyUp, true);
            ticks(40);
            press(mc.options.keyUp, false);
            ticks(4);
            double y = client(() -> player().getY()) - GROUND;
            double moved = client(() -> player().position()).subtract(c).horizontalDistance();
            press(mc.options.keyShift, false);
            if (y > 5) kept++;
            detail += String.format(" [height %.2f, %.2f from the middle]", y, moved);
        }
        check("sneak-edge", kept == 8, "stayed on in " + kept + " of 8 directions;" + detail);

        // How far away can a survival player use one?
        clearBlocks();
        mode(GameType.SURVIVAL);
        OffGridBlockEntity target = put(Blocks.STONE, new Vec3(222.5, GROUND + 1, 200.5), 0, 0);
        double reach = 0;
        for (double away = 2; away < 5; away += 0.25) {
            tp(222.5, GROUND, 200 - away, 0, 0);
            aim(middle(target));
            if (aimedAt(target)) reach = away;
        }
        info("REACH survival " + reach + ", normal blocks " + client(() -> player().blockInteractionRange()));
        mode(GameType.CREATIVE);

        // Crouch under a tilted block and let go of sneak.
        clearBlocks();
        OffGridBlockEntity roof = put(Blocks.STONE, new Vec3(225.5, GROUND + 1.75, 200.5), 30, 10);
        Truth t = truth(roof);
        tp(225.5, GROUND, 197.5, 0, 0);
        press(mc.options.keyUp, true);
        ticks(20);
        double upright = client(() -> player().getZ());
        press(mc.options.keyShift, true);
        waitFor(60, () -> player().getZ() > 200.45);
        press(mc.options.keyUp, false);
        ticks(5);
        double z = client(() -> player().getZ());
        press(mc.options.keyShift, false);
        ticks(10);
        String pose = client(() -> player().getPose().toString());
        AABB box = client(() -> player().getBoundingBox());
        boolean under = Math.abs(z - 200.5) < 0.6 && upright < 199.9 && pose.equals("CROUCHING");
        double depth = t.depth(box);
        check("crouch-under", under && depth <= 0.001, String.format("upright reached z %.2f, crouched z %.2f, then %s, overlap %.4f", upright, z, pose, depth));

        // Things without collision must not block.
        for (Block b : new Block[]{Blocks.RAIL, Blocks.TORCH, Blocks.POPPY, Blocks.REDSTONE_WIRE}) {
            clearBlocks();
            put(b, new Vec3(230.5, GROUND, 201.5), 20, 30);
            tp(230.5, GROUND, 199.5, 0, 0);
            press(mc.options.keyUp, true);
            ticks(25);
            press(mc.options.keyUp, false);
            double end = client(() -> player().getZ()), y = client(() -> player().getY());
            check("walk-through-" + b.getDescriptionId().replaceAll(".*\\.", ""), end > 202.5 && y < GROUND + 0.01, String.format("walked to z %.2f", end));
        }
    }

    private static void arrow() throws Exception {
        tp(240.5, GROUND, 196.5, 0, 0);
        OffGridBlockEntity wall = put(Blocks.STONE, new Vec3(240.5, GROUND + 1, 201.5), 35, 20);
        Truth t = truth(wall);
        Vec3 c = middle(wall);
        Arrow a = server(() -> {
            Arrow x = new Arrow(level(), 240.5, c.y, 197.0, new ItemStack(Items.ARROW), null);
            x.shoot(0, 0, 1, 1.5f, 0);
            level().addFreshEntity(x);
            return x;
        });
        double[] deepest = {0};
        double maxZ = 0;
        for (int i = 0; i < 10; i++) { ticks(1); maxZ = Math.max(maxZ, server(a::getZ)); }
        double face = t.clip(new Vec3(240.5, c.y, 197), new Vec3(240.5, c.y, 205)).z;
        check("arrow", maxZ <= face + 0.3 && blocks().size() == 1, String.format("arrow got to z %.2f, face at %.2f, block still there: %s", maxZ, face, blocks().size() == 1));
    }

    private static void buildFrame(double x, double y, double z) throws Exception {
        for (int i = 0; i < 4; i++) for (int j = 0; j < 5; j++)
            if (i == 0 || i == 3 || j == 0 || j == 4) put(Blocks.OBSIDIAN, new Vec3(x + i, y + j, z), 3, 3);
    }

    private static int portals() throws Exception {
        int n = 0;
        for (OffGridBlockEntity b : blocks()) if (state(b).is(Blocks.NETHER_PORTAL)) n++;
        return n;
    }

    private static void portal() throws Exception {
        tp(260.5, GROUND, 200.5, 0, 0);
        buildFrame(259.5, GROUND, 203.5);
        hold(Items.FLINT_AND_STEEL);
        tp(260.5, GROUND, 201.5, 0, 0);
        use(new Vec3(260.5, GROUND + 0.98, 203.3));
        int lit = portals();
        if (lit == 0) { use(new Vec3(260.5, GROUND + 1.0, 203.5)); lit = portals(); }
        screenshot("portal");
        if (!check("portal-light", lit == 6, lit + " portal blocks")) return;
        walkInto(204.0);
        boolean nether = waitFor(200, () -> mc.level != null && mc.level.dimension() == Level.NETHER);
        press(mc.options.keyUp, false);
        ticks(20);
        String at = client(() -> player().position().toString());
        check("portal-to-nether", nether, "in the nether at " + at);
        if (!nether) return;
        // Come back through one built there.
        ticks(125);
        Vec3 p = client(() -> player().position());
        double bx = Math.floor(p.x), by = Math.floor(p.y), bz = Math.floor(p.z);
        command("execute in minecraft:the_nether run fill " + (int) (bx - 3) + " " + (int) by + " " + (int) (bz - 2) + " " + (int) (bx + 4) + " " + (int) (by + 6) + " " + (int) (bz + 5) + " air");
        command("execute in minecraft:the_nether run fill " + (int) (bx - 3) + " " + (int) (by - 1) + " " + (int) (bz - 2) + " " + (int) (bx + 4) + " " + (int) (by - 1) + " " + (int) (bz + 5) + " stone");
        buildFrame(bx - 0.5, by, bz + 3.5);
        hold(Items.FLINT_AND_STEEL);
        tp(bx + 0.5, by, bz + 1.3, 0, 0);
        use(new Vec3(bx + 0.5, by + 0.98, bz + 3.3));
        int back = portals();
        press(mc.options.keyUp, true);
        press(mc.options.keyJump, true);
        boolean home = waitFor(200, () -> mc.level != null && mc.level.dimension() == Level.OVERWORLD);
        press(mc.options.keyUp, false);
        press(mc.options.keyJump, false);
        ticks(20);
        check("portal-back", home, back + " portal blocks in the nether, home at " + client(() -> player().position().toString()));
        if (!home) { command("execute in minecraft:overworld run tp @a 260.5 -60 199"); ticks(20); }
        ticks(125);
        tp(260.5, GROUND, 199.8, 0, 0);
        ticks(20);
        int before = portals();
        OffGridBlockEntity side = null;
        for (OffGridBlockEntity b : blocks()) if (state(b).is(Blocks.OBSIDIAN) && middle(b).distanceTo(new Vec3(259.5, GROUND + 1.5, 203.5)) < 0.4) side = b;
        tp(260.5, GROUND, 201.3, 0, 0);
        attack(middle(side));
        ticks(5);
        check("portal-breaks", before == 6 && portals() == 0, before + " portal blocks before breaking the frame, " + portals() + " after");
    }

    private static void walkInto(double z) throws Exception {
        press(mc.options.keyUp, true);
        client(() -> { look(0, 0); return null; });
        press(mc.options.keyJump, true);
        ticks(12);
        press(mc.options.keyJump, false);
    }

    private static void speed() throws Exception {
        tp(300.5, GROUND, 200.5, 0, 0);
        server(() -> {
            for (int i = 0; i < 50; i++) {
                Mob m = EntityTypes.COW.create(level(), EntitySpawnReason.COMMAND);
                m.snapTo(296 + i % 10, GROUND, 203 + i / 10 * 2, 0, 0);
                level().addFreshEntity(m);
            }
            return null;
        });
        ticks(120);
        double without = server(() -> mc.getSingleplayerServer().getAverageTickTimeNanos() / 1.0e6);
        for (int i = 0; i < 200; i++) {
            int k = i;
            server(() -> OffGridPlacement.spawnHeadless(level(), Blocks.STONE.defaultBlockState(), 294.5 + k % 14 * 1.1, GROUND + 0.3, 202 + k / 14 * 1.0,
                    OffGridPlacement.lookRotation(k * 37, k % 40), 0, 0));
        }
        ticks(120);
        double with = server(() -> mc.getSingleplayerServer().getAverageTickTimeNanos() / 1.0e6);
        screenshot("speed");
        check("speed", with < 25, String.format("50 cows: %.2f ms per tick, with 200 tilted blocks among them %.2f ms (limit is 50)", without, with));
    }

    private static void reload() throws Exception {
        tp(320.5, GROUND, 200.5, 0, 0);
        OffGridBlockEntity chest = put(Blocks.CHEST, new Vec3(320.5, GROUND, 202.6), 40, 25);
        put(Blocks.OAK_STAIRS, new Vec3(322.5, GROUND, 202.6), 70, -35);
        server(() -> { ((Container) level().getBlockEntity(chest.getShadowPos())).setItem(3, new ItemStack(Items.DIAMOND, 7)); return null; });
        List<Vec3> before = new ArrayList<>();
        for (OffGridBlockEntity b : blocks()) before.add(middle(b));
        String folder = server(() -> mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).normalize().getFileName().toString());
        client(() -> { mc.level.disconnect(Component.literal("test")); mc.disconnectWithSavingScreen(); return null; });
        ticks(40);
        client(() -> { mc.createWorldOpenFlows().openWorld(folder, () -> {}); return null; });
        boolean in = waitFor(1200, () -> mc.player != null && mc.level != null && mc.gui.screen() == null);
        ticks(60);
        List<OffGridBlockEntity> l = blocks();
        double fit = 0, moved = 0;
        for (OffGridBlockEntity b : l) {
            fit = Math.max(fit, misfit(b));
            Vec3 m = middle(b);
            moved = Math.max(moved, before.stream().mapToDouble(m::distanceTo).min().orElse(9));
        }
        check("reload", in && l.size() == 2 && fit < 0.001 && moved < 0.001, String.format("%d of 2 blocks back, moved %.6f, hitbox and drawing differ by %.6f", l.size(), moved, fit));
        for (OffGridBlockEntity b : l) if (state(b).is(Blocks.CHEST)) {
            hold(null);
            use(middle(b));
            ticks(5);
            int n = client(() -> player().containerMenu.slots.get(3).getItem().getCount());
            check("reload-chest", n == 7, "opened it after reloading and saw " + n + " of 7 diamonds");
            closeMenu();
        }
    }
}
