package com.ToasterStudios.offgridblocks.observer;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Fires off-grid observers when a block is placed/broken in the direction they visually face.
 * This is independent of the redstone mirror's exact cardinal cells — it uses the observer's real
 * (tilted) facing, so it works regardless of how the observer is rotated.
 */
public final class OffGridObservers {

    private OffGridObservers() {}

    private static final double RANGE = 2.0;
    private static final double FACING_DOT = 0.45; // how aligned the change must be with the facing

    /** Call when an off-grid block is placed or broken at {@code cell}. */
    public static void notifyChange(ServerLevel world, BlockPos cell) {
        AABB near = new AABB(cell).inflate(RANGE);
        Vec3 cellCenter = Vec3.atCenterOf(cell);
        for (OffGridBlockEntity obs : OffGridBlockEntity.find(world, near,
                e -> e.getRepresentedState().getBlock() instanceof ObserverBlock)) {
            Vec3 toCell = cellCenter.subtract(obs.getBlockCenter());
            if (toCell.lengthSqr() < 1.0e-4) continue; // the observer itself
            if (obs.getObserverFacing().dot(toCell.normalize()) > FACING_DOT) {
                obs.fireObserverPulse(world);
            }
        }
    }
}
