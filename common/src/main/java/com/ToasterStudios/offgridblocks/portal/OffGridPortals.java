package com.ToasterStudios.offgridblocks.portal;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Off-grid nether portals. Lighting off-grid obsidian with flint &amp; steel detects the rectangular
 * opening (by grid-cell flood fill) and fills it with non-solid off-grid portal blocks. Standing in
 * a portal block teleports the player to the opposite dimension after a short cooldown.
 *
 * Off-grid obsidian is read at the GRID-CELL level (each off-grid obsidian's center cell), so frames
 * built roughly on the grid work; arbitrarily tilted frames are approximated to their cells.
 */
public final class OffGridPortals {

    private OffGridPortals() {}

    private static final int MAX_PORTAL = 23 * 23; // vanilla allows up to 23x23
    private static final Map<UUID, Long> teleportCooldown = new HashMap<>();

    /** Called from the flint&steel-on-obsidian interaction. Returns true if a portal was lit. */
    public static boolean tryLight(ServerLevel world, BlockPos clickedObsidianCell, Direction clickedFace) {
        // Seed = the empty cell just off the clicked face.
        BlockPos seed = clickedObsidianCell.relative(clickedFace);
        if (!isEmptyCell(world, seed)) {
            // Maybe they clicked the bottom obsidian from above; try straight up.
            seed = clickedObsidianCell.above();
            if (!isEmptyCell(world, seed)) return false;
        }

        // Try both vertical planes; use whichever bounds cleanly. The plane NORMAL is X or Z; the
        // portal's HORIZONTAL_AXIS is the in-plane horizontal axis (the other one).
        Set<BlockPos> interior = floodFill(world, seed, Direction.Axis.X);
        Direction.Axis horizontalAxis = Direction.Axis.Z; // normal X → portal lies along Z
        if (interior == null) {
            interior = floodFill(world, seed, Direction.Axis.Z);
            horizontalAxis = Direction.Axis.X; // normal Z → portal lies along X
        }
        if (interior == null || interior.isEmpty()) return false;

        BlockState portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS, horizontalAxis);
        for (BlockPos cell : interior) {
            OffGridPlacement.spawnPortalBlock(world, portal,
                    cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5);
        }
        return true;
    }

    /**
     * Flood-fill empty cells in the vertical plane perpendicular to {@code planeNormalAxis}, bounded by
     * off-grid obsidian. Returns the interior cells, or null if the region is unbounded or too large.
     */
    private static Set<BlockPos> floodFill(ServerLevel world, BlockPos seed, Direction.Axis planeNormalAxis) {
        // In-plane directions: always vertical (UP/DOWN) plus the one horizontal axis that is NOT the normal.
        Direction[] dirs;
        if (planeNormalAxis == Direction.Axis.X) {
            dirs = new Direction[]{Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH};
        } else {
            dirs = new Direction[]{Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST};
        }

        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(seed);
        visited.add(seed);

        while (!queue.isEmpty()) {
            BlockPos cell = queue.poll();
            if (visited.size() > MAX_PORTAL) return null; // unbounded / too big
            for (Direction d : dirs) {
                BlockPos n = cell.relative(d);
                if (visited.contains(n)) continue;
                if (isObsidianCell(world, n)) continue;      // frame boundary — stop
                if (!isEmptyCell(world, n)) return null;       // blocked by some other block — invalid
                visited.add(n);
                queue.add(n);
            }
        }
        return visited;
    }

    private static boolean isObsidianCell(ServerLevel world, BlockPos cell) {
        AABB box = new AABB(cell).deflate(0.25);
        for (OffGridBlockEntity e : OffGridBlockEntity.find(world, box, e -> true)) {
            if (e.getRepresentedState().is(Blocks.OBSIDIAN)) return true;
        }
        return false;
    }

    /** A cell is "empty" if no off-grid block occupies it (portal blocks don't count as blocking). */
    private static boolean isEmptyCell(ServerLevel world, BlockPos cell) {
        AABB box = new AABB(cell).deflate(0.25);
        for (OffGridBlockEntity e : OffGridBlockEntity.find(world, box, e -> true)) {
            if (!e.isPortal()) return false;
        }
        return true;
    }

    // ---- Frame broken: extinguish the portal ----

    /** Called when an off-grid obsidian block is broken — removes any portal connected to it. */
    public static void onObsidianBroken(ServerLevel world, BlockPos obsidianCell) {
        for (Direction d : Direction.values()) {
            BlockPos n = obsidianCell.relative(d);
            if (portalAt(world, n) != null) {
                removeConnectedPortal(world, n);
            }
        }
    }

    private static OffGridBlockEntity portalAt(ServerLevel world, BlockPos cell) {
        AABB box = new AABB(cell).deflate(0.25);
        for (OffGridBlockEntity e : OffGridBlockEntity.find(world, box, OffGridBlockEntity::isPortal)) {
            return e;
        }
        return null;
    }

    private static void removeConnectedPortal(ServerLevel world, BlockPos start) {
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start);
        int guard = 0;
        while (!queue.isEmpty() && guard++ < MAX_PORTAL * 2) {
            BlockPos cell = queue.poll();
            OffGridBlockEntity p = portalAt(world, cell);
            if (p != null) p.discardWithDisplay();
            for (Direction d : Direction.values()) {
                BlockPos n = cell.relative(d);
                if (visited.contains(n)) continue;
                if (portalAt(world, n) != null) {
                    visited.add(n);
                    queue.add(n);
                }
            }
        }
    }

    // ---- Teleport ----

    public static void onPlayerInPortal(ServerLevel world, Player player) {
        if (!(player instanceof ServerPlayer sp)) return;
        long now = world.getGameTime();
        Long last = teleportCooldown.get(sp.getUUID());
        if (last != null && now - last < 120L) return; // 6s cooldown so we don't bounce back instantly
        teleportCooldown.put(sp.getUUID(), now);

        ResourceKey<Level> destKey = world.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER;
        ServerLevel dest = world.getServer().getLevel(destKey);
        if (dest == null) return;

        double scale = destKey == Level.NETHER ? 0.125 : 8.0;
        double x = player.getX() * scale;
        double z = player.getZ() * scale;
        int yClampLow = destKey == Level.NETHER ? 10 : dest.getMinY() + 5;
        int yClampHigh = destKey == Level.NETHER ? 118 : 200;
        int y = Math.max(yClampLow, Math.min(yClampHigh, (int) player.getY()));

        // Build a small obsidian landing platform with headroom so the player doesn't arrive in
        // lava / the void.
        BlockPos base = BlockPos.containing(x, y, z);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                dest.setBlock(base.offset(dx, -1, dz), Blocks.OBSIDIAN.defaultBlockState(), Block.UPDATE_ALL);
                for (int dy = 0; dy <= 2; dy++) {
                    dest.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                }
            }
        }

        sp.teleport(new TeleportTransition(dest, new Vec3(base.getX() + 0.5, base.getY(), base.getZ() + 0.5),
                Vec3.ZERO, sp.getYRot(), sp.getXRot(), TeleportTransition.DO_NOTHING));
        sp.sendOverlayMessage(Component.literal("Whoosh."));
    }
}
