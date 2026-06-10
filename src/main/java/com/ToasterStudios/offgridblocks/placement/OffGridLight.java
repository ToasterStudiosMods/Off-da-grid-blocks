package com.ToasterStudios.offgridblocks.placement;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LightBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

/**
 * Off-grid visuals are rendered by BlockDisplay entities, which emit no block light.
 * To make luminous blocks (glowstone, sea lantern, torches, etc.) actually light up the
 * area, we place an invisible vanilla {@code minecraft:light} block at the grid cell
 * containing the off-grid visual. It has no model and no collision, so it doesn't disturb
 * the off-grid look; light just radiates from the nearest grid cell (within ~0.5 blocks).
 */
public final class OffGridLight {

    private OffGridLight() {}

    /**
     * If {@code state} emits light and the containing grid cell is replaceable (air/water/etc.),
     * place a light block there. Returns the light block's position, or null if none was placed.
     */
    public static BlockPos placeFor(ServerWorld world, BlockState state, double centerX, double centerY, double centerZ) {
        int luminance = state.getLuminance();
        if (luminance <= 0) return null;

        BlockPos pos = BlockPos.ofFloored(centerX, centerY, centerZ);
        BlockState existing = world.getBlockState(pos);
        // Only replace air / fluids / other replaceable blocks so we never overwrite real builds.
        if (!existing.isAir() && !existing.isReplaceable()) return null;

        BlockState light = Blocks.LIGHT.getDefaultState()
                .with(LightBlock.LEVEL_15, Math.min(15, luminance))
                .with(LightBlock.WATERLOGGED, existing.getFluidState().isStill());
        world.setBlockState(pos, light, Block.NOTIFY_ALL);
        return pos;
    }

    /** Remove a previously placed light block (only if it's still a light block). */
    public static void remove(ServerWorld world, BlockPos pos) {
        if (pos == null) return;
        BlockState state = world.getBlockState(pos);
        if (state.isOf(Blocks.LIGHT)) {
            boolean waterlogged = state.get(LightBlock.WATERLOGGED);
            world.setBlockState(pos,
                    waterlogged ? Blocks.WATER.getDefaultState() : Blocks.AIR.getDefaultState(),
                    Block.NOTIFY_ALL);
        }
    }
}
