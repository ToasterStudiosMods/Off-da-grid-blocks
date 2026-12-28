package com.ToasterStudios.offgridblocks;

import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import com.ToasterStudios.offgridblocks.portal.OffGridPortals;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.block.Block;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CakeBlock;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.event.GameEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class OffGridBlocks implements ModInitializer {
    public static final String MOD_ID = "offgridblocks";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ModEntities.register();
        registerEntityInteractions();
        com.ToasterStudios.offgridblocks.rail.OffGridRails.register();
        LOGGER.info("Off Grid Blocks initialized.");
    }

    /**
     * Mirror the vanilla right-click chain on an off-grid block entity:
     *   1. If not sneaking, try the item-on-block interaction (e.g. flint+steel on TNT).
     *   2. If not sneaking, try the block's own onUse (opens crafting tables, anvils, doors, etc.).
     *   3. Otherwise (or if both passed), place a new off-grid block adjacent if holding a BlockItem.
     *
     * The block's onUse is invoked with a faked BlockHitResult pointing at the entity's BlockPos.
     * This is enough for blocks whose onUse only opens a screen (crafting table, anvil, etc.).
     * Blocks that require a real BlockEntity (chest, furnace, hopper) will get a null lookup and
     * silently do nothing — that's the engine limitation, documented separately.
     */
    private void registerEntityInteractions() {
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!(entity instanceof OffGridBlockEntity offGrid)) return ActionResult.PASS;
            if (world.isClient) return ActionResult.SUCCESS;
            if (!(world instanceof ServerWorld serverWorld)) return ActionResult.PASS;

            ItemStack stack = player.getStackInHand(hand);
            boolean sneaking = player.isSneaking();

            // Choose the interaction target. If this off-grid block has a shadow (BlockEntity-backed),
            // forward onUse to the REAL block in the shadow region so vanilla lookups find a valid BE.
            // Otherwise fall back to faking the position at the entity itself.
            BlockPos targetPos;
            BlockState state;
            if (offGrid.getShadowPos() != null) {
                targetPos = offGrid.getShadowPos();
                BlockState shadowState = serverWorld.getBlockState(targetPos);
                state = shadowState.isAir() ? offGrid.getRepresentedState() : shadowState;
            } else {
                targetPos = offGrid.getBlockPos();
                state = offGrid.getRepresentedState();
            }
            Vec3d hitVec = hitResult != null ? hitResult.getPos() : offGrid.getBlockCenter();
            Vec3d normal = offGrid.surfaceNormal(hitVec);
            Direction face = Direction.getFacing(normal.x, normal.y, normal.z);
            BlockHitResult fakeHit = new BlockHitResult(hitVec, face, targetPos, false);

            if (!sneaking) {
                // Minecart item on an off-grid rail: spawn a real minecart there (OffGridRails then
                // drives it along the off-grid track).
                if (stack.getItem() == Items.MINECART
                        && offGrid.getRepresentedState().getBlock() instanceof net.minecraft.block.AbstractRailBlock) {
                    Vec3d c = offGrid.getBlockCenter();
                    var cart = net.minecraft.entity.EntityType.MINECART.create(serverWorld);
                    if (cart != null) {
                        cart.refreshPositionAndAngles(c.x, c.y, c.z, player.getYaw(), 0f);
                        serverWorld.spawnEntity(cart);
                        if (!player.getAbilities().creativeMode) stack.decrement(1);
                        return ActionResult.SUCCESS;
                    }
                }

                // Flint & steel on off-grid obsidian: light a nether portal.
                if (stack.getItem() == Items.FLINT_AND_STEEL
                        && offGrid.getRepresentedState().isOf(Blocks.OBSIDIAN)) {
                    BlockPos obsidianCell = BlockPos.ofFloored(offGrid.getBlockCenter());
                    boolean lit = OffGridPortals.tryLight(serverWorld, obsidianCell, face);
                    if (lit) {
                        serverWorld.playSound(null, obsidianCell,
                                net.minecraft.sound.SoundEvents.ITEM_FLINTANDSTEEL_USE,
                                net.minecraft.sound.SoundCategory.BLOCKS, 1.0f, 1.0f);
                        return ActionResult.SUCCESS;
                    }
                }

                // Beds: vanilla's onUse calls trySleep which fails the "bed within 3 blocks"
                // distance check (our shadow bed is millions of blocks away). Replace it with a
                // simple "skip to morning if it's night" handler.
                if (state.getBlock() instanceof BedBlock) {
                    return tryOffGridSleep(serverWorld, player);
                }

                // Cake: vanilla's onUse gates on player.canConsume(false), which is false in
                // survival at full hunger (only creative bypasses it) — so off-grid cake looked
                // creative-only. Handle it ourselves so it's always eatable.
                if (state.getBlock() instanceof CakeBlock) {
                    return eatOffGridCake(serverWorld, player, targetPos, state);
                }

                // Block's own onUse (crafting table, anvil, lever toggle, door open, etc.)
                ActionResult useResult = state.onUse(serverWorld, player, fakeHit);
                if (useResult.isAccepted()) return useResult;
            }

            // 3. Sneaking, or nothing else handled it: place a new off-grid block adjacent if applicable.
            if (stack.getItem() instanceof BlockItem blockItem) {
                boolean placed = OffGridPlacement.place(
                        serverWorld, player,
                        blockItem.getBlock().getDefaultState(),
                        hitVec, normal
                );
                if (placed && !player.getAbilities().creativeMode) {
                    stack.decrement(1);
                }
                return ActionResult.SUCCESS;
            }

            return ActionResult.PASS;
        });
    }

    /**
     * Right-click on an off-grid bed: replicate "sleep through the night" without going through
     * vanilla's distance-bound {@code PlayerEntity#trySleep}. If it's not night, refuse like vanilla does.
     */
    /**
     * Eat a slice of an off-grid cake. Always allowed (unlike vanilla, which blocks survival
     * players at full hunger). Increments the shadow cake's BITES and removes it when finished;
     * the off-grid entity's shadow-sync then updates the visual / discards itself.
     */
    private static ActionResult eatOffGridCake(ServerWorld world, PlayerEntity player, BlockPos shadowPos, BlockState state) {
        // Feed the player exactly like vanilla cake (2 hunger, 0.1 saturation per slice).
        player.getHungerManager().add(2, 0.1F);

        // CakeBlock.BITES is the vanilla 0..6 property; at 6 the last slice is eaten.
        int bites = state.get(CakeBlock.BITES);
        if (bites < 6) {
            world.setBlockState(shadowPos, state.with(CakeBlock.BITES, bites + 1), Block.NOTIFY_ALL);
        } else {
            world.removeBlock(shadowPos, false);
        }

        world.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ENTITY_GENERIC_EAT, SoundCategory.PLAYERS, 0.8F, 1.0F);
        world.emitGameEvent(player, GameEvent.EAT, player.getPos());
        return ActionResult.SUCCESS;
    }

    private static ActionResult tryOffGridSleep(ServerWorld world, PlayerEntity player) {
        // Explicit time-of-day check (don't rely on isDay()/ambientDarkness). Vanilla's sleep
        // window is ~12542..23459 ticks of the day; thunderstorms also allow sleep.
        long dayTime = world.getTimeOfDay() % 24000L;
        boolean night = dayTime > 12541L && dayTime < 23459L;
        boolean storm = world.isThundering();
        if (!night && !storm) {
            player.sendMessage(Text.translatable("block.minecraft.bed.no_sleep"), true);
            return ActionResult.CONSUME;
        }

        // Advance to the next dawn (next multiple of 24000 absolute ticks) and clear weather.
        long absolute = world.getTimeOfDay();
        long nextDawn = ((absolute / 24000L) + 1L) * 24000L;
        world.setTimeOfDay(nextDawn);
        world.setWeather(0, 0, false, false);
        player.sendMessage(Text.literal("Good morning!"), true);
        return ActionResult.SUCCESS;
    }
}
