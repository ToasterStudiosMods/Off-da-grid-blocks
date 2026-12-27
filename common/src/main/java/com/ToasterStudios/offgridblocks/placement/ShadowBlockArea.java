package com.ToasterStudios.offgridblocks.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A hidden, force-loaded region where the mod stores REAL blocks paired to off-grid blocks
 * that need a block entity. The player only sees the
 * BlockDisplay visual at the
 * off-grid position; vanilla interactions (right-clicks, container screens, smelting,
 * etc.) go through the real block + BE living here.
 *
 * Trade-offs documented in the OffGridBlocks readme: hopper/comparator outputs are local
 * to this region, lit-state doesn't propagate to the visual without an extra sync pass,
 * pistons still don't work.
 */
public final class ShadowBlockArea {
    private static final Logger LOG = LoggerFactory.getLogger("OffGridBlocks/Shadow");

    // Far-from-spawn corner of the world, near the top of the world so we sit in pure air
    // and don't have terrain blocks (stone/dirt/ores) as neighbors of our shadow blocks.
    // y=200 is above the highest terrain generation in any vanilla biome.
    private static final int ORIGIN_X = 29_999_984;
    private static final int ORIGIN_Y = 200;
    private static final int ORIGIN_Z = 29_999_984;

    // 16 x 16 x 64 = 16384 slots per world dimension. Slots are SPACING blocks apart on each
    // axis so adjacent shadow blocks don't see each other (no double-chest formation, no
    // redstone propagation between unrelated off-grid blocks).
    private static final int WIDTH = 16;
    private static final int HEIGHT = 64;
    private static final int DEPTH = 16;
    private static final int SPACING = 2;
    private static final int MAX_SLOTS = WIDTH * HEIGHT * DEPTH;

    // --- Position-preserving MIRROR region (for redstone components) ---
    // Redstone needs adjacency, which the sequential slots above destroy. Redstone-type blocks
    // instead map their GRID CELL into this region preserving relative positions (modulo the
    // region size), so an off-grid redstone line becomes a real connected redstone line here.
    private static final int MIRROR_ORIGIN_X = 29_990_000;
    private static final int MIRROR_ORIGIN_Y = 64;
    private static final int MIRROR_ORIGIN_Z = 29_990_000;
    private static final int MIRROR_SX = 256;
    private static final int MIRROR_SY = 128;
    private static final int MIRROR_SZ = 256;

    private ShadowBlockArea() {}

    /** Map an off-grid block's grid cell to its mirror position (adjacency-preserving, wraps at region size). */
    public static BlockPos mirrorPos(BlockPos gridCell) {
        return new BlockPos(
                MIRROR_ORIGIN_X + Math.floorMod(gridCell.getX(), MIRROR_SX),
                MIRROR_ORIGIN_Y + Math.floorMod(gridCell.getY(), MIRROR_SY),
                MIRROR_ORIGIN_Z + Math.floorMod(gridCell.getZ(), MIRROR_SZ));
    }

    /**
     * Place a redstone-type block in the mirror at the position matching its grid cell, so it
     * connects to neighbouring off-grid redstone. Returns the mirror position used.
     */
    public static BlockPos allocateMirror(ServerLevel world, BlockState state, BlockPos gridCell) {
        BlockPos pos = mirrorPos(gridCell);
        // Force-load + fully tick this chunk so redstone updates / scheduled ticks (repeaters,
        // observers) actually process.
        world.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
        world.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, true);

        // Support floor: only add a barrier if nothing is already below (don't overwrite a
        // redstone block / component that legitimately sits beneath this one).
        if (world.getBlockState(pos.below()).isAir()) {
            world.setBlock(pos.below(), Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        world.setBlock(pos, state, Block.UPDATE_ALL); // UPDATE_ALL so redstone re-evaluates
        return pos;
    }

    private static boolean isMirrorPos(BlockPos pos) {
        int dx = pos.getX() - MIRROR_ORIGIN_X;
        int dy = pos.getY() - MIRROR_ORIGIN_Y;
        int dz = pos.getZ() - MIRROR_ORIGIN_Z;
        return dx >= 0 && dx < MIRROR_SX && dy >= 0 && dy < MIRROR_SY && dz >= 0 && dz < MIRROR_SZ;
    }

    /**
     * Find the first empty slot, place {@code state} there, and return its position.
     * Returns null if the region is full.
     */
    public static BlockPos allocate(ServerLevel world, BlockState state) {
        ensureLoaded(world);
        for (int i = 0; i < MAX_SLOTS; i++) {
            BlockPos pos = indexToPos(i);
            if (world.isOutsideBuildHeight(pos)) break; // shorter dimensions have fewer slots
            if (world.getBlockState(pos).isAir()) {
                // Clear a 3x3x3 air bubble so stray terrain can't be a neighbor of our shadow block.
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            BlockPos neighbor = pos.offset(dx, dy, dz);
                            if (!world.getBlockState(neighbor).isAir()) {
                                world.setBlock(neighbor, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                            }
                        }
                    }
                }
                // Place an inert, solid, NON-conducting support directly under the slot. Without it,
                // blocks that need a floor (redstone dust, repeaters, comparators, torches, rails,
                // pressure plates, flowers on dirt...) pop off in the open shadow region — which made
                // the off-grid copy read "air" and delete itself ("can't place redstone"). Barrier is
                // solid (supports them) but doesn't conduct redstone (no cross-talk between slots).
                world.setBlock(pos.below(), Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS);
                world.setBlock(pos, state, Block.UPDATE_CLIENTS);
                return pos;
            }
        }
        LOG.warn("Off-grid shadow region full ({} slots). Cannot allocate new BlockEntity-backed block.", MAX_SLOTS);
        return null;
    }

    /** Free a slot (and its support barrier). Items in any container BE are the caller's responsibility. */
    public static void free(ServerLevel world, BlockPos pos) {
        if (pos == null || !isShadowPos(pos)) return;
        // UPDATE_ALL so neighbouring mirror redstone re-evaluates — when a source block is broken,
        // dependent dust/lamps/repeaters depower instead of staying stuck on.
        world.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (world.getBlockState(pos.below()).is(Blocks.BARRIER)) {
            world.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    public static boolean isShadowPos(BlockPos pos) {
        if (isMirrorPos(pos)) return true;
        int dx = pos.getX() - ORIGIN_X;
        int dz = pos.getZ() - ORIGIN_Z;
        // Don't constrain by Y: any block in the shadow column counts, so off-grid blocks
        // placed under older Y origins (migrations from 100 -> 200) are still recognized
        // by the interaction-range mixin and stay openable.
        return dx >= 0 && dx < WIDTH * SPACING
                && dz >= 0 && dz < DEPTH * SPACING;
    }

    private static BlockPos indexToPos(int i) {
        int dx = (i % WIDTH) * SPACING;
        int dz = ((i / WIDTH) % DEPTH) * SPACING;
        int dy = (i / (WIDTH * DEPTH)) * SPACING;
        return new BlockPos(ORIGIN_X + dx, ORIGIN_Y + dy, ORIGIN_Z + dz);
    }

    /** Force-load all chunks the shadow region overlaps so BlockEntities keep ticking. */
    public static void ensureLoaded(ServerLevel world) {
        int chunkOriginX = ORIGIN_X >> 4;
        int chunkOriginZ = ORIGIN_Z >> 4;
        int chunksX = ((WIDTH * SPACING) + 15) >> 4;
        int chunksZ = ((DEPTH * SPACING) + 15) >> 4;
        for (int cx = 0; cx < chunksX; cx++) {
            for (int cz = 0; cz < chunksZ; cz++) {
                world.setChunkForced(chunkOriginX + cx, chunkOriginZ + cz, true);
                // Force a synchronous full-load so block entities at this chunk are ready to
                // tick immediately (furnaces smelt, hoppers move items, etc.) instead of waiting
                // for the chunk system to promote the chunk to ticking on a later tick.
                world.getChunk(chunkOriginX + cx, chunkOriginZ + cz, ChunkStatus.FULL, true);
            }
        }
    }
}
