package com.ToasterStudios.offgridblocks.entity;

import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import com.ToasterStudios.offgridblocks.portal.OffGridPortals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.saveddata.WeatherData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Right-clicking an off-grid block, following the same order as vanilla:
 *   1. If not sneaking, try the special cases (minecart on a rail, flint and steel, beds, cake).
 *   2. If not sneaking, try the block's own use (opens crafting tables, anvils, doors, etc.).
 *   3. Otherwise, place a new off-grid block against this one if holding a block.
 */
final class OffGridInteractions {
    private OffGridInteractions() {}

    static InteractionResult use(OffGridBlockEntity offGrid, Player player, InteractionHand hand, Vec3 hitVec) {
        if (!(offGrid.level() instanceof ServerLevel level)) return InteractionResult.SUCCESS;

        ItemStack stack = player.getItemInHand(hand);

        // If this off-grid block has a shadow (a real block in the hidden region), use that one so that
        // vanilla finds a valid block entity. Otherwise pretend the block is where the entity is.
        BlockPos targetPos = offGrid.blockPosition();
        BlockState state = offGrid.getRepresentedState();
        if (offGrid.getShadowPos() != null) {
            targetPos = offGrid.getShadowPos();
            BlockState shadowState = level.getBlockState(targetPos);
            if (!shadowState.isAir()) state = shadowState;
        }
        Vec3 normal = offGrid.surfaceNormal(hitVec);
        Direction face = Direction.getApproximateNearest(normal);

        if (!player.isSecondaryUseActive()) {
            // Minecart item on an off-grid rail: spawn a real minecart there (OffGridRails then
            // drives it along the off-grid track).
            if (stack.is(Items.MINECART) && offGrid.getRepresentedState().getBlock() instanceof BaseRailBlock) {
                Vec3 c = offGrid.getBlockCenter();
                var cart = EntityTypes.MINECART.create(level, EntitySpawnReason.SPAWN_ITEM_USE);
                if (cart != null) {
                    cart.snapTo(c.x, c.y, c.z, player.getYRot(), 0f);
                    level.addFreshEntity(cart);
                    if (!player.hasInfiniteMaterials()) stack.shrink(1);
                    return InteractionResult.SUCCESS;
                }
            }

            // Flint & steel on off-grid obsidian: light a nether portal.
            if (stack.is(Items.FLINT_AND_STEEL) && offGrid.getRepresentedState().is(Blocks.OBSIDIAN)) {
                BlockPos obsidianCell = BlockPos.containing(offGrid.getBlockCenter());
                if (OffGridPortals.tryLight(level, obsidianCell, face)) {
                    level.playSound(null, obsidianCell, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
                    return InteractionResult.SUCCESS;
                }
            }

            // Beds: vanilla only lets you sleep next to a real bed. Replace it with a simple
            // "skip to morning if it's night".
            if (state.getBlock() instanceof AbstractBedBlock) return sleep(level, player);

            // Cake: vanilla refuses survival players who aren't hungry, which made off-grid cake look
            // creative-only. Handle it ourselves so it's always eatable.
            if (state.getBlock() instanceof CakeBlock && offGrid.getShadowPos() != null) {
                return eatCake(level, player, targetPos, state);
            }

            // Block's own use (crafting table, anvil, lever toggle, door open, etc.)
            InteractionResult result = state.useWithoutItem(level, player, new BlockHitResult(hitVec, face, targetPos, false));
            if (result.consumesAction()) return result;
        }

        // Sneaking, or nothing else handled it: place a new off-grid block against this one.
        if (stack.getItem() instanceof BlockItem blockItem) {
            boolean placed = OffGridPlacement.place(level, player, blockItem.getBlock().defaultBlockState(), hitVec, normal);
            if (placed && !player.hasInfiniteMaterials()) stack.shrink(1);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /**
     * Eat a slice of an off-grid cake. Increments the shadow cake's BITES and removes it when finished;
     * the off-grid entity's shadow-sync then updates the visual / discards itself.
     */
    private static InteractionResult eatCake(ServerLevel level, Player player, BlockPos shadowPos, BlockState state) {
        player.getFoodData().eat(2, 0.1F); // exactly like vanilla cake

        int bites = state.getValue(CakeBlock.BITES);
        if (bites < CakeBlock.MAX_BITES) {
            level.setBlock(shadowPos, state.setValue(CakeBlock.BITES, bites + 1), Block.UPDATE_ALL);
        } else {
            level.removeBlock(shadowPos, false);
        }
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.GENERIC_EAT, SoundSource.PLAYERS, 0.8F, 1.0F);
        level.gameEvent(player, GameEvent.EAT, player.position());
        return InteractionResult.SUCCESS;
    }

    /** Sleep through the night without vanilla's check that a real bed is within reach. */
    private static InteractionResult sleep(ServerLevel level, Player player) {
        long now = level.getDefaultClockTime();
        long dayTime = now % 24000L;
        boolean night = dayTime > 12541L && dayTime < 23459L; // vanilla's sleep window
        if (!night && !level.isThundering()) {
            player.sendOverlayMessage(Component.translatable("block.minecraft.bed.no_sleep"));
            return InteractionResult.CONSUME;
        }
        // Advance to the next dawn (next multiple of 24000 absolute ticks) and clear weather.
        level.dimensionType().defaultClock().ifPresent(
                clock -> level.clockManager().setTotalTicks(clock, (now / 24000L + 1L) * 24000L));
        WeatherData weather = level.getWeatherData();
        weather.setRainTime(0);
        weather.setRaining(false);
        weather.setThunderTime(0);
        weather.setThundering(false);
        player.sendOverlayMessage(Component.literal("Good morning!"));
        return InteractionResult.SUCCESS;
    }
}
