package com.ToasterStudios.offgridblocks.collision;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.EmptyBlockView;

import java.util.ArrayList;
import java.util.List;

/** Reads a block's shape in its own 0..1 space, lined up with how a BlockDisplay draws it. */
public final class BlockShapes {
    private BlockShapes() {}

    /** What the crosshair can hit. Blocks with no shape of their own count as a full cube. */
    public static VoxelShape outline(BlockState state) {
        VoxelShape shape = withoutOffset(state, state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN));
        return shape.isEmpty() ? VoxelShapes.fullCube() : shape;
    }

    /** What stops an entity. Empty for rails, torches, flowers and so on. */
    public static List<double[]> collision(BlockState state) {
        VoxelShape shape = withoutOffset(state, state.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN));
        List<double[]> boxes = new ArrayList<>();
        if (shape.isEmpty()) return boxes;
        // Vanilla makes fences and walls 1.5 blocks tall to stop jumping. Off the grid that would be an
        // invisible lump sticking out at an angle, so keep to what can be seen.
        Box visible = bounds(state);
        for (Box b : shape.getBoundingBoxes()) {
            double maxY = Math.min(b.maxY, visible.maxY);
            if (maxY > b.minY) boxes.add(new double[]{b.minX, b.minY, b.minZ, b.maxX, maxY, b.maxZ});
        }
        return boxes;
    }

    public static List<double[]> boxes(VoxelShape shape) {
        List<double[]> boxes = new ArrayList<>();
        for (Box b : shape.getBoundingBoxes()) boxes.add(new double[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ});
        return boxes;
    }

    public static Box bounds(BlockState state) {
        return outline(state).getBoundingBox();
    }

    /** Flowers and bamboo are nudged about per position in the world, but a BlockDisplay draws them unmoved. */
    private static VoxelShape withoutOffset(BlockState state, VoxelShape shape) {
        if (!state.hasModelOffset() || shape.isEmpty()) return shape;
        Vec3d offset = state.getModelOffset(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        return followsOffset(state) ? shape.offset(-offset.x, -offset.y, -offset.z) : shape;
    }

    /** Tall plants and grass are drawn nudged but keep a centred shape, so see whether the shape really moves. */
    private static boolean followsOffset(BlockState state) {
        VoxelShape here = state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        if (here.isEmpty()) return false;
        for (int i = 1; i < 16; i++) {
            BlockPos other = new BlockPos(i, 0, i * 3);
            if (state.getModelOffset(EmptyBlockView.INSTANCE, other).squaredDistanceTo(state.getModelOffset(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)) < 1.0e-4) continue;
            VoxelShape there = state.getOutlineShape(EmptyBlockView.INSTANCE, other);
            return !there.isEmpty() && there.getBoundingBox().getCenter().squaredDistanceTo(here.getBoundingBox().getCenter()) > 1.0e-6;
        }
        return false;
    }

    /** The box versions up to 2.0.0 turned a block about, nudge included. Needed to line up with their drawings. */
    public static Box boundsBeforeTilt(BlockState state) {
        VoxelShape shape = state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        return shape.isEmpty() ? new Box(0, 0, 0, 1, 1, 1) : shape.getBoundingBox();
    }
}
