package com.ToasterStudios.offgridblocks.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;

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
    public static BlockPos placeFor(ServerLevel world, BlockState state, double centerX, double centerY, double centerZ) {
        int luminance = state.getLightEmission();
        if (luminance <= 0) return null;

        BlockPos pos = BlockPos.containing(centerX, centerY, centerZ);
        BlockState existing = world.getBlockState(pos);
        // Only replace air / fluids / other replaceable blocks so we never overwrite real builds.
        if (!existing.isAir() && !existing.canBeReplaced()) return null;

        BlockState light = Blocks.LIGHT.defaultBlockState()
                .setValue(LightBlock.LEVEL, Math.min(15, luminance))
                .setValue(LightBlock.WATERLOGGED, existing.getFluidState().isSource());
        world.setBlock(pos, light, Block.UPDATE_ALL);
        return pos;
    }

    /** Remove a previously placed light block (only if it's still a light block). */
    public static void remove(ServerLevel world, BlockPos pos) {
        if (pos == null) return;
        BlockState state = world.getBlockState(pos);
        if (state.is(Blocks.LIGHT)) {
            boolean waterlogged = state.getValue(LightBlock.WATERLOGGED);
            world.setBlock(pos,
                    waterlogged ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_ALL);
        }
    }
}
