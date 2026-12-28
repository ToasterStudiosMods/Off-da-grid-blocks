package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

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
        OffGridBlockEntity b = put(block, new Vec3(X, EYE - 0.5, Z), yaw, pitch);
        mode(GameType.SURVIVAL);
        return b;
    }

    /** Stand so that the eye is exactly {@code distance} from the drawn surface, looking straight at it. */
    private static void stand(OffGridBlockEntity b, double distance) throws Exception {
        double face = truth(b).clip(new Vec3(X, EYE, Z - 3), new Vec3(X, EYE, Z + 3)).z;
        standAt(face - distance);
    }

    private static void standAt(double z) throws Exception {
        tp(X, GROUND, z, 0, 0);
        client(() -> { look(0, 0); return null; });
        ticks(3);
    }

    private static void range(double blocks) throws Exception {
        server(() -> { serverPlayer().getAttribute(Attributes.BLOCK_INTERACTION_RANGE).setBaseValue(blocks); return null; });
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
        boolean in = client(() -> mc.hitResult.getType() == HitResult.Type.BLOCK);
        standAt(210 - 4.51);
        boolean out = client(() -> mc.hitResult.getType() == HitResult.Type.BLOCK && ((BlockHitResult) mc.hitResult).getBlockPos().getZ() == 210);
        command("setblock 340 -59 210 air");
        check("reach-normal-block", in && !out, "for comparison, normal stone from 4.49: " + in + ", from 4.51: " + out);
    }

    private static void breaking() throws Exception {
        OffGridBlockEntity b = atEyeLevel(Blocks.STONE, 35, 20);
        hold(null);
        stand(b, 4.51);
        click(mc.options.keyAttack);
        int outside = blocks().size();
        stand(b, 4.49);
        click(mc.options.keyAttack);
        ticks(3);
        check("reach-break", outside == 1 && blocks().isEmpty() && drops().size() == 1,
                "left after a hit from 4.51: " + outside + ", from 4.49: " + blocks().size() + ", dropped " + drops());

        // A short-range weapon doesn't stop you breaking normal blocks, so it shouldn't stop this.
        OffGridBlockEntity c = atEyeLevel(Blocks.STONE, 35, 20);
        server(() -> {
            ItemStack s = new ItemStack(Items.STICK);
            s.set(DataComponents.ATTACK_RANGE, new AttackRange(0, 2, 0, 2, 0.3f, 1));
            serverPlayer().getInventory().setSelectedItem(s);
            return null;
        });
        stand(c, 4.49);
        click(mc.options.keyAttack);
        ticks(3);
        check("reach-break-short-weapon", blocks().isEmpty(), "left after a hit from 4.49 with a 2-block weapon: " + blocks().size());
    }

    private static void using() throws Exception {
        OffGridBlockEntity chest = atEyeLevel(Blocks.CHEST, 20, 15);
        hold(null);
        stand(chest, 4.51);
        click(mc.options.keyUse);
        boolean outside = client(() -> !(player().containerMenu instanceof InventoryMenu));
        closeMenu();
        stand(chest, 4.49);
        click(mc.options.keyUse);
        String opened = client(() -> player().containerMenu.getClass().getSimpleName());
        ticks(60);
        boolean open = client(() -> !(player().containerMenu instanceof InventoryMenu) && mc.gui.screen() != null);
        boolean onServer = server(() -> !(serverPlayer().containerMenu instanceof InventoryMenu));
        closeMenu();
        check("reach-chest", !outside && open && onServer, "opened from 4.51: " + outside + ", from 4.49: " + opened + ", still open 3 seconds later: " + (open && onServer));

        clearBlocks();
        OffGridBlockEntity lever = put(Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR),
                new Vec3(X, EYE - 0.2, Z), new Vec3(0, 1, 0), 20, 15);
        stand(lever, 4.51);
        click(mc.options.keyUse);
        boolean far = state(lever).getValue(BlockStateProperties.POWERED);
        stand(lever, 4.49);
        click(mc.options.keyUse);
        ticks(3);
        check("reach-lever", !far && state(lever).getValue(BlockStateProperties.POWERED), "switched from 4.51: " + far + ", from 4.49: " + state(lever).getValue(BlockStateProperties.POWERED));
    }

    private static void placing() throws Exception {
        OffGridBlockEntity b = atEyeLevel(Blocks.STONE, 35, 20);
        hold(Items.STONE);
        stand(b, 4.51);
        click(mc.options.keyUse);
        int outside = blocks().size();
        stand(b, 4.49);
        click(mc.options.keyUse);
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
        boolean refused = blocks().size() == 1 && !state(b).getValue(BlockStateProperties.POWERED);
        standAt(near - 5.4);
        send(b, false);
        boolean used = state(b).getValue(BlockStateProperties.POWERED);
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
        click(mc.options.keyUse);
        ticks(3);
        boolean on = client(() -> !(player().containerMenu instanceof InventoryMenu));
        closeMenu();
        click(mc.options.keyAttack);
        ticks(3);
        boolean gone = blocks().isEmpty();
        range(4.5);
        check("reach-follows-attribute", !past && aimed && on && gone, "block reach 8, from 8.01: aimed " + past + "; from 7.9: aimed " + aimed + ", used " + on + ", broke " + gone);
    }

    private static void send(OffGridBlockEntity b, boolean attack) throws Exception {
        client(() -> {
            OffGridBlockEntity c = clientCopy(b);
            if (attack) mc.gameMode.attack(player(), c);
            else mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundInteractPacket(
                    c.getId(), InteractionHand.MAIN_HAND, c.getBlockCenter().subtract(c.position()), false));
            return null;
        });
        ticks(6);
    }

    private static void cow() throws Exception {
        clearBlocks();
        mode(GameType.SURVIVAL);
        hold(null);
        Mob cow = server(() -> {
            Mob m = EntityTypes.COW.create(level(), EntitySpawnReason.COMMAND);
            m.setNoAi(true);
            m.setNoGravity(true);
            m.snapTo(X, GROUND + 0.9, Z, 0, 0);
            level().addFreshEntity(m);
            return m;
        });
        ticks(10);
        double face = server(() -> cow.getBoundingBox().minZ);
        float health = server(cow::getHealth);
        StringBuilder detail = new StringBuilder();
        boolean ok = true;
        for (double d : new double[]{4.4, 3.5, 3.05, 2.95}) {
            standAt(face - d);
            boolean aimed = client(() -> mc.hitResult instanceof EntityHitResult h && h.getEntity().getId() == cow.getId());
            click(mc.options.keyAttack);
            ticks(3);
            boolean hurt = server(cow::getHealth) < health;
            detail.append(String.format(" [%.2f: aimed %s, hurt %s]", d, aimed, hurt));
            ok &= aimed == (d < 3) && hurt == (d < 3);
        }
        check("reach-cow", ok, "a cow is still only reachable within 3:" + detail);
    }
}
