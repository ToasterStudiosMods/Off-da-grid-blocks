package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Plays the game from its own thread, handing each action to the client or server thread. Logs "OGTEST PASS|FAIL|INFO". */
public final class AutoTest {
    public interface Hooks {
        void offgridtest$pick();
    }

    static final Logger LOG = LoggerFactory.getLogger("OGTEST");
    static Minecraft mc;
    static volatile long tick;
    static volatile Runnable everyTick;
    private static boolean started;
    static int pass, fail;

    public static void onClientTick(Minecraft client) {
        mc = client;
        tick++;
        Runnable r = everyTick;
        if (r != null && client.player != null) r.run();
        if (!started && client.gui.overlay() == null && client.gui.screen() != null && tick > 40) {
            started = true;
            Thread t = new Thread(AutoTest::run, "offgrid-autotest");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void run() {
        String only = System.getProperty("offgridtest", "all");
        try {
            createWorld();
            if (only.equals("all") || only.contains("hitbox")) HitboxTests.run();
            if (only.equals("all") || only.contains("features")) FeatureTests.run();
            if (only.equals("all") || only.contains("reach")) ReachTests.run();
        } catch (Throwable t) {
            LOG.error("OGTEST FAIL script: stopped", t);
            fail++;
        }
        LOG.info("OGTEST SUMMARY pass={} fail={}", pass, fail);
        mc.execute(mc::stop);
    }

    private static void createWorld() throws Exception {
        client(() -> {
            mc.createWorldOpenFlows().createFreshLevel("offgridtest-" + System.currentTimeMillis(),
                    new LevelSettings("Off Grid Test", GameType.CREATIVE,
                            new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(1L, false, false),
                    lookup -> lookup.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                    mc.gui.screen());
            return null;
        });
        waitFor(1200, () -> mc.player != null && mc.level != null && mc.gui.screen() == null);
        ticks(40);
        check("world", mc.player != null, "joined a singleplayer world");
        for (String c : new String[]{"time set noon", "weather clear", "gamerule advance_time false", "gamerule advance_weather false"}) command(c);
    }

    // -- threads --------------------------------------------------------------------

    static <T> T client(Callable<T> c) throws Exception {
        return mc.submit(() -> call(c)).get(60, TimeUnit.SECONDS);
    }

    static <T> T server(Callable<T> c) throws Exception {
        IntegratedServer s = mc.getSingleplayerServer();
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
            Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> {});
            return null;
        });
        ticks(2);
    }

    // -- playing --------------------------------------------------------------------

    static LocalPlayer player() {
        return mc.player;
    }

    static ServerPlayer serverPlayer() {
        return mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
    }

    static ServerLevel level() {
        return serverPlayer().level();
    }

    static void command(String c) throws Exception {
        server(() -> {
            IntegratedServer s = mc.getSingleplayerServer();
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), c);
            return null;
        });
    }

    static void tp(double x, double y, double z, double yaw, double pitch) throws Exception {
        server(() -> {
            serverPlayer().connection.teleport(x, y, z, (float) yaw, (float) pitch);
            return null;
        });
        ticks(4);
        client(() -> {
            player().setDeltaMovement(Vec3.ZERO);
            return null;
        });
    }

    static void look(double yaw, double pitch) {
        LocalPlayer p = player();
        p.setYRot((float) yaw);
        p.setXRot((float) pitch);
        p.yRotO = p.getYRot();
        p.xRotO = p.getXRot();
    }

    static void lookAt(Vec3 target) {
        Vec3 d = target.subtract(player().getEyePosition());
        look(Math.toDegrees(Math.atan2(-d.x, d.z)), -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
    }

    static void press(KeyMapping key, boolean down) throws Exception {
        client(() -> {
            key.setDown(down);
            return null;
        });
    }

    /** One press of a mouse button, through the same key handling as a real one. */
    static void click(KeyMapping key) throws Exception {
        client(() -> {
            KeyMapping.click(key.getDefaultKey());
            return null;
        });
        ticks(6);
    }

    static void clearBlocks() throws Exception {
        server(() -> {
            java.util.List<Entity> all = new java.util.ArrayList<>();
            level().getAllEntities().forEach(all::add);
            for (Entity e : all) {
                if (e == null || e.isRemoved()) continue;
                if (e instanceof OffGridBlockEntity b) b.discardWithDisplay();
                else if (!(e instanceof ServerPlayer)) e.discard();
            }
            return null;
        });
        ticks(3);
    }

    /** The client's copy of the display that draws this block. */
    static Truth truth(OffGridBlockEntity onServer) throws Exception {
        int id = server(() -> level().getEntity(onServer.getDisplayUuid()).getId());
        waitFor(40, () -> mc.level.getEntity(id) instanceof Display.BlockDisplay d && d.renderState() != null && d.tickCount > 1);
        return client(() -> new Truth((Display.BlockDisplay) mc.level.getEntity(id)));
    }

    static OffGridBlockEntity clientCopy(OffGridBlockEntity onServer) {
        return (OffGridBlockEntity) mc.level.getEntity(onServer.getId());
    }
}
