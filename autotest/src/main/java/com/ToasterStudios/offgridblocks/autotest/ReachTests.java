package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.util.Hand;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.world.GameMode;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.state.property.Properties;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;

import static com.ToasterStudios.offgridblocks.autotest.AutoTest.*;
import static com.ToasterStudios.offgridblocks.autotest.FeatureTests.*;

/** Survival players reach off-grid blocks from as far as normal ones, and nothing else from further than before. */
final class ReachTests {
    private static final double GROUND = -60, EYE = GROUND + 1.62, X = 340.5, Z = 210.5;

    static void run() throws Exception {
        standAt(Z - 6); // load the area first
        ticks(60);
        test("reach-aim", ReachTests::aim);
        test("reach-break", ReachTests::breaking);
        test("reach-use", ReachTests::using);
        test("reach-place", ReachTests::placing);
        test("reach-server", ReachTests::serverLimits);
        test("reach-cow", ReachTests::cow);
        test("reach-reset", () -> range(4.5));
    }

    private static OffGridBlockEntity atEyeLevel(Block block, double yaw, double pitch) throws Exception {
        clearBlocks();
        OffGridBlockEntity b = put(block, new Vec3d(X, EYE - 0.5, Z), yaw, pitch);
        mode(GameMode.SURVIVAL);
        return b;
    }

    /** Stand so that the eye is exactly {@code distance} from the drawn surface, looking straight at it. */
    private static void stand(OffGridBlockEntity b, double distance) throws Exception {
        double face = truth(b).clip(new Vec3d(X, EYE, Z - 3), new Vec3d(X, EYE, Z + 3)).z;
        standAt(face - distance);
    }

    private static void standAt(double z) throws Exception {
        tp(X, GROUND, z, 0, 0);
        client(() -> { look(0, 0); return null; });
        ticks(3);
    }

    private static void range(double blocks) throws Exception {
        server(() -> { serverPlayer().getAttributeInstance(EntityAttributes.PLAYER_BLOCK_INTERACTION_RANGE).setBaseValue(blocks); return null; });
        ticks(4);
    }

    private static void aim() throws Exception {
        for (double[] tilt : new double[][]{{0, 0}, {35, 20}, {70, -50}}) {
            OffGridBlockEntity b = atEyeLevel(Blocks.STONE, tilt[0], tilt[1]);
            stand(b, 4.49);
            boolean in = aimedAt(b);
            stand(b, 4.51);
            boolean out = aimedAt(b);
            check(String.format("reach-aim-%.0f/%.0f", tilt[0], tilt[1]), in && !out, "aimed at from 4.49: " + in + ", from 4.51: " + out);
        }
        clearBlocks();
        command("setblock 340 -59 210 stone");
        ticks(4);
        standAt(210 - 4.49);
        boolean in = client(() -> mc.crosshairTarget.getType() == HitResult.Type.BLOCK);
        standAt(210 - 4.51);
        boolean out = client(() -> mc.crosshairTarget.getType() == HitResult.Type.BLOCK && ((BlockHitResult) mc.crosshairTarget).getBlockPos().getZ() == 210);
        command("setblock 340 -59 210 air");
        check("reach-normal-block", in && !out, "for comparison, normal stone from 4.49: " + in + ", from 4.51: " + out);
    }

    private static void breaking() throws Exception {
        OffGridBlockEntity b = atEyeLevel(Blocks.STONE, 35, 20);
        hold(null);
        stand(b, 4.51);
        click(mc.options.attackKey);
        int outside = blocks().size();
        stand(b, 4.49);
        click(mc.options.attackKey);
        ticks(3);
        check("reach-break", outside == 1 && blocks().isEmpty() && drops().size() == 1,
                "left after a hit from 4.51: " + outside + ", from 4.49: " + blocks().size() + ", dropped " + drops());

    }

    private static void using() throws Exception {
        OffGridBlockEntity chest = atEyeLevel(Blocks.CHEST, 20, 15);
        hold(null);
        stand(chest, 4.51);
        click(mc.options.useKey);
        boolean outside = client(() -> !(player().currentScreenHandler instanceof PlayerScreenHandler));
        closeMenu();
        stand(chest, 4.49);
        click(mc.options.useKey);
        String opened = client(() -> player().currentScreenHandler.getClass().getSimpleName());
        ticks(60);
        boolean open = client(() -> !(player().currentScreenHandler instanceof PlayerScreenHandler) && mc.currentScreen != null);
        boolean onServer = server(() -> !(serverPlayer().currentScreenHandler instanceof PlayerScreenHandler));
        closeMenu();
        check("reach-chest", !outside && open && onServer, "opened from 4.51: " + outside + ", from 4.49: " + opened + ", still open 3 seconds later: " + (open && onServer));

        clearBlocks();
        OffGridBlockEntity lever = put(Blocks.LEVER.getDefaultState().with(Properties.BLOCK_FACE, BlockFace.FLOOR),
                new Vec3d(X, EYE - 0.2, Z), new Vec3d(0, 1, 0), 20, 15);
        stand(lever, 4.51);
        click(mc.options.useKey);
        boolean far = state(lever).get(Properties.POWERED);
        stand(lever, 4.49);
        click(mc.options.useKey);
        ticks(3);
        check("reach-lever", !far && state(lever).get(Properties.POWERED), "switched from 4.51: " + far + ", from 4.49: " + state(lever).get(Properties.POWERED));
    }

    private static void placing() throws Exception {
        OffGridBlockEntity b = atEyeLevel(Blocks.STONE, 35, 20);
        hold(Items.STONE);
        stand(b, 4.51);
        click(mc.options.useKey);
        int outside = blocks().size();
        stand(b, 4.49);
        click(mc.options.useKey);
        ticks(3);
        check("reach-place", outside == 1 && blocks().size() == 2 && held() == 15,
                "blocks after a click from 4.51: " + outside + ", from 4.49: " + blocks().size() + ", " + held() + " of 16 left");
    }

    /** Send clicks straight to the server, as a cheating client could, and check it draws its own line. */
    private static void serverLimits() throws Exception {
        OffGridBlockEntity b = atEyeLevel(Blocks.LEVER, 0, 0);
        hold(null);
        double near = server(() -> b.getBoundingBox().minZ);
        standAt(near - 5.6);
        send(b, false);
        send(b, true);
        boolean refused = blocks().size() == 1 && !state(b).get(Properties.POWERED);
        standAt(near - 5.4);
        send(b, false);
        boolean used = state(b).get(Properties.POWERED);
        send(b, true);
        check("reach-server", refused && used && blocks().isEmpty(),
                "5.6 blocks away refused: " + refused + "; 5.4 away (vanilla allows blocks 1 extra) used: " + used + ", broke: " + blocks().isEmpty());

        // With block reach raised to 8, both sides have to follow it; entity reach plus slack ends at 6.
        OffGridBlockEntity c = atEyeLevel(Blocks.CHEST, 20, 15);
        range(8);
        stand(c, 8.01);
        boolean past = aimedAt(c);
        stand(c, 7.9);
        boolean aimed = aimedAt(c);
        click(mc.options.useKey);
        ticks(3);
        boolean on = client(() -> !(player().currentScreenHandler instanceof PlayerScreenHandler));
        closeMenu();
        click(mc.options.attackKey);
        ticks(3);
        boolean gone = blocks().isEmpty();
        range(4.5);
        check("reach-follows-attribute", !past && aimed && on && gone, "block reach 8, from 8.01: aimed " + past + "; from 7.9: aimed " + aimed + ", used " + on + ", broke " + gone);
    }

    private static void send(OffGridBlockEntity b, boolean attack) throws Exception {
        client(() -> {
            OffGridBlockEntity c = clientCopy(b);
            if (attack) mc.interactionManager.attackEntity(player(), c);
            else mc.getNetworkHandler().sendPacket(net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket.interactAt(
                    c, false, Hand.MAIN_HAND, c.getBlockCenter().subtract(c.getPos())));
            return null;
        });
        ticks(6);
    }

    private static void cow() throws Exception {
        clearBlocks();
        mode(GameMode.SURVIVAL);
        hold(null);
        MobEntity cow = server(() -> {
            MobEntity m = EntityType.COW.create(level());
            m.setAiDisabled(true);
            m.setNoGravity(true);
            m.refreshPositionAndAngles(X, GROUND + 0.9, Z, 0, 0);
            level().spawnEntity(m);
            return m;
        });
        ticks(10);
        double face = server(() -> cow.getBoundingBox().minZ);
        float health = server(cow::getHealth);
        StringBuilder detail = new StringBuilder();
        boolean ok = true;
        for (double d : new double[]{4.4, 3.5, 3.05, 2.95}) {
            standAt(face - d);
            boolean aimed = client(() -> mc.crosshairTarget instanceof EntityHitResult h && h.getEntity().getId() == cow.getId());
            click(mc.options.attackKey);
            ticks(3);
            boolean hurt = server(cow::getHealth) < health;
            detail.append(String.format(" [%.2f: aimed %s, hurt %s]", d, aimed, hurt));
            ok &= aimed == (d < 3) && hurt == (d < 3);
        }
        check("reach-cow", ok, "a cow is still only reachable within 3:" + detail);
    }
}
