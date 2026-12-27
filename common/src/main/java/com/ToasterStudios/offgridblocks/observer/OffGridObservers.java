package com.ToasterStudios.offgridblocks.observer;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.block.ObserverBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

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
    public static void notifyChange(ServerWorld world, BlockPos cell) {
        Box near = new Box(cell).expand(RANGE);
        Vec3d cellCenter = Vec3d.ofCenter(cell);
        for (OffGridBlockEntity obs : world.getEntitiesByClass(OffGridBlockEntity.class, near,
                e -> e.getRepresentedState().getBlock() instanceof ObserverBlock)) {
            Vec3d toCell = cellCenter.subtract(obs.getBoundingBox().getCenter());
            if (toCell.lengthSquared() < 1.0e-4) continue; // the observer itself
            if (obs.getObserverFacing().dotProduct(toCell.normalize()) > FACING_DOT) {
                obs.fireObserverPulse(world);
            }
        }
    }
}
