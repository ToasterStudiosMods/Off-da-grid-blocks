package com.ToasterStudios.offgridblocks.autotest;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static com.ToasterStudios.offgridblocks.autotest.AutoTest.*;

/**
 * Two halves run as two games: {@code make} builds a world with an older version of the mod, only by
 * clicking, and {@code check} opens that world with this version.
 */
final class OldWorldTests {
    static final String WORLD = "offgridold";
    private static final double GROUND = -60;
    private static final Block[] BLOCKS = {Blocks.STONE, Blocks.OAK_STAIRS, Blocks.STONE_SLAB, Blocks.OAK_FENCE, Blocks.CHEST,
            Blocks.OAK_DOOR, Blocks.RED_BED, Blocks.STICKY_PISTON, Blocks.LEVER, Blocks.RAIL, Blocks.SUNFLOWER, Blocks.POPPY, Blocks.GLOWSTONE, Blocks.WHITE_CARPET};

    private static Path notes() {
        return mc.runDirectory.toPath().resolve("offgridtest-old.txt");
    }

    private static List<OffGridBlockEntity> all() throws Exception {
        return server(() -> {
            List<OffGridBlockEntity> l = new ArrayList<>();
            for (Entity e : level().iterateEntities()) if (e instanceof OffGridBlockEntity b && !b.isRemoved()) l.add(b);
            return l;
        });
    }

    private static List<String> displays() throws Exception {
        return server(() -> {
            List<String> l = new ArrayList<>();
            for (Entity e : level().iterateEntities()) if (e instanceof DisplayEntity.BlockDisplayEntity && !e.isRemoved())
                l.add(String.format(java.util.Locale.ROOT, "%s %.4f %.4f %.4f", e.getUuid(), e.getX(), e.getY(), e.getZ()));
            l.sort(null);
            return l;
        });
    }

    static void make() throws Exception {
        for (int i = 0; i < BLOCKS.length; i++) {
            Block b = BLOCKS[i];
            double x = 0.5 + i * 4;
            tp(x + (i % 3 - 1) * 1.2, GROUND, 18.0, 0, 0);
            server(() -> { serverPlayer().getInventory().clear(); serverPlayer().getInventory().setStack(serverPlayer().getInventory().selectedSlot, new ItemStack(b, 4)); return null; });
            ticks(5);
            int before = all().size();
            client(() -> { lookAt(new Vec3d(x, GROUND, 20.0)); return null; });
            ticks(3);
            click(mc.options.useKey);
            ticks(3);
            check("old-place-" + b.getTranslationKey(), all().size() > before, (all().size() - before) + " part(s)");
        }
        for (OffGridBlockEntity e : all()) if (e.getRepresentedState().isOf(Blocks.CHEST))
            server(() -> { ((Inventory) level().getBlockEntity(e.getShadowPos())).setStack(3, new ItemStack(Items.DIAMOND, 7)); return null; });
        ticks(20);
        List<String> lines = new ArrayList<>(displays());
        lines.addFirst(String.valueOf(all().size()));
        Files.write(notes(), lines);
        info("old world: " + lines);
        tp(24, GROUND, 8, 0, 15);
        screenshot("old-made");
    }

    static void verify() throws Exception {
        ticks(80);
        List<String> before = Files.readAllLines(notes());
        int count = Integer.parseInt(before.removeFirst());
        List<OffGridBlockEntity> now = all();
        check("old-count", now.size() == count && displays().equals(before), now.size() + " of " + count + " parts, "
                + displays().size() + " of " + before.size() + " drawings, all where they were: " + displays().equals(before));
        tp(24, GROUND, 8, 0, 15);
        screenshot("old-opened");

        double worst = 0;
        int fitted = 0;
        for (OffGridBlockEntity b : now) {
            if (b.getDisplayUuid() == null) continue;
            tp(b.getX(), GROUND, b.getZ() - 3, 0, 20);
            double fit = FeatureTests.misfit(b);
            if (fit > 0.001) info("misfit " + b.getRepresentedState() + " " + fit);
            worst = Math.max(worst, fit);
            fitted++;
        }
        check("old-fit", worst < 0.001 && fitted > 10, String.format("%d hitboxes, worst difference from the drawing %.6f", fitted, worst));

        for (OffGridBlockEntity b : now) if (b.getRepresentedState().isOf(Blocks.RED_BED) && b.getDisplayUuid() != null) {
            tp(b.getX(), GROUND, b.getZ() - 3, 0, 20);
            HitboxTests.bedAims("old-bed", b);
        }
        for (OffGridBlockEntity b : now) if (b.getRepresentedState().isOf(Blocks.CHEST)) {
            use(b);
            int n = client(() -> player().currentScreenHandler.slots.get(3).getStack().getCount());
            check("old-chest", n == 7, "saw " + n + " of 7 diamonds");
            FeatureTests.closeMenu();
        }
        for (OffGridBlockEntity b : now) if (b.getRepresentedState().isOf(Blocks.OAK_DOOR)) {
            use(b);
            List<Boolean> open = new ArrayList<>();
            for (OffGridBlockEntity d : now) if (d.getRepresentedState().isOf(Blocks.OAK_DOOR)) open.add(d.getRepresentedState().get(Properties.OPEN));
            check("old-door", open.equals(List.of(true, true)), "halves open: " + open);
            break;
        }
        int broken = 0;
        for (OffGridBlockEntity b : now) {
            if (b.isRemoved()) continue;
            aim(b);
            if (!client(() -> mc.crosshairTarget instanceof EntityHitResult h && h.getEntity().getId() == b.getId())) info("not aimed at " + b.getRepresentedState());
            click(mc.options.attackKey);
            if (b.isRemoved()) broken++;
        }
        ticks(5);
        check("old-break", all().isEmpty() && displays().isEmpty(), broken + " hits, " + all().size() + " hitboxes and " + displays().size() + " drawings left");
    }

    private static void aim(OffGridBlockEntity b) throws Exception {
        Vec3d c = server(b::getBlockCenter);
        tp(c.x, GROUND, c.z - 2.6, 0, 0);
        client(() -> { lookAt(c); return null; });
        ticks(3);
    }

    private static void use(OffGridBlockEntity b) throws Exception {
        server(() -> { serverPlayer().getInventory().clear(); return null; });
        ticks(3);
        aim(b);
        click(mc.options.useKey);
        ticks(5);
    }
}
