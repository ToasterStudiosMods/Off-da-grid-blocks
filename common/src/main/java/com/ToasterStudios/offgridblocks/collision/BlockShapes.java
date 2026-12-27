package com.ToasterStudios.offgridblocks.collision;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/** Reads a block's shape in its own 0..1 space, lined up with how a BlockDisplay draws it. */
public final class BlockShapes {
    private BlockShapes() {}

    /** What the crosshair can hit. Blocks with no shape of their own count as a full cube. */
    public static VoxelShape outline(BlockState state) {
        VoxelShape shape = withoutOffset(state, state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        return shape.isEmpty() ? Shapes.block() : shape;
    }

    /** What stops an entity. Empty for rails, torches, flowers and so on. */
    public static List<double[]> collision(BlockState state) {
        VoxelShape shape = withoutOffset(state, state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        List<double[]> boxes = new ArrayList<>();
        if (shape.isEmpty()) return boxes;
        // Vanilla makes fences and walls 1.5 blocks tall to stop jumping. Off the grid that would be an
        // invisible lump sticking out at an angle, so keep to what can be seen.
        AABB visible = bounds(state);
        for (AABB b : shape.toAabbs()) {
            double maxY = Math.min(b.maxY, visible.maxY);
            if (maxY > b.minY) boxes.add(new double[]{b.minX, b.minY, b.minZ, b.maxX, maxY, b.maxZ});
        }
        return boxes;
    }

    public static List<double[]> boxes(VoxelShape shape) {
        List<double[]> boxes = new ArrayList<>();
        for (AABB b : shape.toAabbs()) boxes.add(new double[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ});
        return boxes;
    }

    public static AABB bounds(BlockState state) {
        return outline(state).bounds();
    }

    /** Flowers and bamboo are nudged about per position in the world, but a BlockDisplay draws them unmoved. */
    private static VoxelShape withoutOffset(BlockState state, VoxelShape shape) {
        if (!state.hasOffsetFunction() || shape.isEmpty()) return shape;
        Vec3 offset = state.getOffset(BlockPos.ZERO);
        return shape.move(-offset.x, -offset.y, -offset.z);
    }
}
