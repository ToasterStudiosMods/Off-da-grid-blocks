package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.Difficulty;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.Entity;
import net.minecraft.world.GameMode;
import net.minecraft.world.level.LevelInfo;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.world.gen.GeneratorOptions;
import net.minecraft.world.gen.WorldPresets;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Plays the game from its own thread, handing each action to the client or server thread. Logs "OGTEST PASS|FAIL|INFO". */
public final class AutoTest {
    static final Logger LOG = LoggerFactory.getLogger("OGTEST");
    static MinecraftClient mc;
    static volatile long tick;
    static volatile Runnable everyTick;
    private static boolean started;
    static int pass, fail;

    public static void onClientTick(MinecraftClient client) {
        mc = client;
        tick++;
        Runnable r = everyTick;
        if (r != null && client.player != null) r.run();
        if (!started && client.getOverlay() == null && client.currentScreen != null && tick > 40) {
            started = true;
            Thread t = new Thread(AutoTest::run, "offgrid-autotest");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void run() {
        String only = System.getProperty("offgridtest", "all");
        try {
            if (only.equals("oldcheck")) openWorld(OldWorldTests.WORLD);
            else createWorld(only.equals("oldmake") ? OldWorldTests.WORLD : "offgridtest-" + System.currentTimeMillis());
            if (only.equals("oldmake")) OldWorldTests.make();
            if (only.equals("oldcheck")) OldWorldTests.verify();
            if (only.equals("all") || only.contains("hitbox")) HitboxTests.run();
            if (only.equals("all") || only.contains("features")) FeatureTests.run();
            if (only.equals("all") || only.contains("reach")) ReachTests.run();
        } catch (Throwable t) {
            LOG.error("OGTEST FAIL script: stopped", t);
            fail++;
        }
        LOG.info("OGTEST SUMMARY pass={} fail={}", pass, fail);
        mc.execute(mc::scheduleStop);
    }

    private static void openWorld(String folder) throws Exception {
        client(() -> { mc.createIntegratedServerLoader().start(folder, () -> {}); return null; });
        waitFor(1200, () -> mc.player != null && mc.world != null && mc.currentScreen == null);
        ticks(40);
    }

    private static void createWorld(String folder) throws Exception {
        client(() -> {
            mc.createIntegratedServerLoader().createAndStart(folder,
                    new LevelInfo("Off Grid Test", GameMode.CREATIVE, false, Difficulty.PEACEFUL, true, new net.minecraft.world.GameRules(), DataConfiguration.SAFE_MODE),
                    new GeneratorOptions(1L, false, false),
                    lookup -> lookup.get(RegistryKeys.WORLD_PRESET).entryOf(WorldPresets.FLAT).value().createDimensionsRegistryHolder(),
                    mc.currentScreen);
            return null;
        });
        waitFor(1200, () -> mc.player != null && mc.world != null && mc.currentScreen == null);
        ticks(40);
        check("world", mc.player != null, "joined a singleplayer world");
        for (String c : new String[]{"time set noon", "weather clear", "gamerule doDaylightCycle false", "gamerule doWeatherCycle false"}) command(c);
    }

    // -- threads --------------------------------------------------------------------

    static <T> T client(Callable<T> c) throws Exception {
        return mc.submit(() -> call(c)).get(60, TimeUnit.SECONDS);
    }

    static <T> T server(Callable<T> c) throws Exception {
        IntegratedServer s = mc.getServer();
        return s.submit(() -> call(c)).get(60, TimeUnit.SECONDS);
    }

    private static <T> T call(Callable<T> c) {
        try {
            return c.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static void ticks(int n) throws InterruptedException {
        long until = tick + n;
        long giveUp = System.currentTimeMillis() + 60_000 + n * 200L;
        while (tick < until && System.currentTimeMillis() < giveUp) Thread.sleep(5);
    }

    static boolean waitFor(int max, BooleanSupplier condition) throws Exception {
        for (int i = 0; i < max; i += 2) {
            if (client(condition::getAsBoolean)) return true;
            ticks(2);
        }
        return false;
    }

    // -- reporting ------------------------------------------------------------------

    static boolean check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            LOG.info("OGTEST PASS {}: {}", name, detail);
        } else {
            fail++;
            LOG.error("OGTEST FAIL {}: {}", name, detail);
        }
        return ok;
    }

    static void info(String s) {
        LOG.info("OGTEST INFO {}", s);
    }

    static void screenshot(String name) throws Exception {
        ticks(3);
        client(() -> {
            ScreenshotRecorder.saveScreenshot(mc.runDirectory, name + ".png", mc.getFramebuffer(), c -> {});
            return null;
        });
        ticks(2);
    }

    // -- playing --------------------------------------------------------------------

    static ClientPlayerEntity player() {
        return mc.player;
    }

    static ServerPlayerEntity serverPlayer() {
        return mc.getServer().getPlayerManager().getPlayerList().getFirst();
    }

    static ServerWorld level() {
        return serverPlayer().getServerWorld();
    }

    static void command(String c) throws Exception {
        server(() -> {
            IntegratedServer s = mc.getServer();
            s.getCommandManager().executeWithPrefix(s.getCommandSource(), c);
            return null;
        });
    }

    static void tp(double x, double y, double z, double yaw, double pitch) throws Exception {
        server(() -> {
            serverPlayer().networkHandler.requestTeleport(x, y, z, (float) yaw, (float) pitch);
            return null;
        });
        ticks(4);
        client(() -> {
            player().setVelocity(Vec3d.ZERO);
            return null;
        });
    }

    static void look(double yaw, double pitch) {
        ClientPlayerEntity p = player();
        p.setYaw((float) yaw);
        p.setPitch((float) pitch);
        p.prevYaw = p.getYaw();
        p.prevPitch = p.getPitch();
    }

    static void lookAt(Vec3d target) {
        Vec3d d = target.subtract(player().getEyePos());
        look(Math.toDegrees(Math.atan2(-d.x, d.z)), -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
    }

    static void press(KeyBinding key, boolean down) throws Exception {
        client(() -> {
            key.setPressed(down);
            return null;
        });
    }

    /** One press of a mouse button, through the same key handling as a real one. */
    static void click(KeyBinding key) throws Exception {
        client(() -> {
            KeyBinding.onKeyPressed(key.getDefaultKey());
            return null;
        });
        ticks(6);
    }

    static void clearBlocks() throws Exception {
        server(() -> {
            java.util.List<Entity> all = new java.util.ArrayList<>();
            level().iterateEntities().forEach(all::add);
            for (Entity e : all) {
                if (e == null || e.isRemoved()) continue;
                if (e instanceof OffGridBlockEntity b) b.discardWithDisplay();
                else if (!(e instanceof ServerPlayerEntity)) e.discard();
            }
            return null;
        });
        ticks(3);
    }

    /** The client's copy of the display that draws this block. */
    static Truth truth(OffGridBlockEntity onServer) throws Exception {
        int id = server(() -> level().getEntity(onServer.getDisplayUuid()).getId());
        waitFor(40, () -> mc.world.getEntityById(id) instanceof DisplayEntity.BlockDisplayEntity d && d.getRenderState() != null && d.age > 1);
        return client(() -> new Truth((DisplayEntity.BlockDisplayEntity) mc.world.getEntityById(id)));
    }

    static OffGridBlockEntity clientCopy(OffGridBlockEntity onServer) {
        return (OffGridBlockEntity) mc.world.getEntityById(onServer.getId());
    }
}
