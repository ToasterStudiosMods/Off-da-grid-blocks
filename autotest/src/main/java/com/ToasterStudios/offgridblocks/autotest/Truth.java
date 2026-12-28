package com.ToasterStudios.offgridblocks.autotest;

import net.minecraft.util.math.BlockPos;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.world.EmptyBlockView;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.Box;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import java.util.List;

/**
 * Where a block really is, worked out only from what gets drawn (the BlockDisplay's own matrix) and
 * vanilla's shape for it. Uses none of the mod's collision code, so it can be used to judge it.
 */
final class Truth {
    final Matrix4d toWorld;
    final Matrix4d toBlock;
    final VoxelShape shape;
    final List<Box> boxes;

    Truth(DisplayEntity.BlockDisplayEntity display) {
        Vec3d at = display.getPos();
        toWorld = new Matrix4d().translation(at.x, at.y, at.z)
                .mul(new Matrix4d(display.getRenderState().transformation().interpolate(1f).getMatrix()));
        toBlock = new Matrix4d(toWorld).invert();
        BlockState state = display.getData().blockState();
        shape = state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        boxes = shape.getBoundingBoxes();
    }

    private Truth(Matrix4d toWorld, BlockState state) {
        this.toWorld = toWorld;
        toBlock = new Matrix4d(toWorld).invert();
        shape = state.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        boxes = shape.getBoundingBoxes();
    }

    /** Another block's shape, set beside this one in the same drawing. */
    Truth beside(BlockState state, double x, double y, double z) {
        return new Truth(new Matrix4d(toWorld).translate(x, y, z), state);
    }

    Vec3d world(double x, double y, double z) {
        Vector3d v = toWorld.transformPosition(new Vector3d(x, y, z));
        return new Vec3d(v.x, v.y, v.z);
    }

    Vec3d block(Vec3d p) {
        Vector3d v = toBlock.transformPosition(new Vector3d(p.x, p.y, p.z));
        return new Vec3d(v.x, v.y, v.z);
    }

    /** Where vanilla's own ray test says a line meets the drawn block, or null. */
    Vec3d clip(Vec3d from, Vec3d to) {
        BlockHitResult hit = shape.raycast(block(from), block(to), BlockPos.ORIGIN);
        return hit == null ? null : world(hit.getPos().x, hit.getPos().y, hit.getPos().z);
    }

    /** Distance between an upright box and the drawn block, by projecting back and forth between the two. */
    double distance(Box box) {
        double best = Double.MAX_VALUE;
        for (Box part : boxes) {
            Vec3d p = box.getCenter();
            double d = Double.MAX_VALUE;
            for (int i = 0; i < 4000; i++) {
                Vec3d q = clamp(block(p), part);
                q = world(q.x, q.y, q.z);
                Vec3d next = clamp(q, box);
                d = q.distanceTo(next);
                if (d < 1.0e-9 || next.squaredDistanceTo(p) < 1.0e-20) break;
                p = next;
            }
            best = Math.min(best, d);
        }
        return best;
    }

    /** How far an upright box is sunk into the drawn block: the least it must shrink by to be clear. */
    double depth(Box box) {
        double[] steps = {2.0e-4, 1.0e-3, 5.0e-3, 0.02, 0.05, 0.1, 0.2};
        for (double s : steps) if (distance(box.contract(s)) > s * 0.2) return s;
        return 1;
    }

    private static Vec3d clamp(Vec3d p, Box b) {
        return new Vec3d(Math.clamp(p.x, b.minX, b.maxX), Math.clamp(p.y, b.minY, b.maxY), Math.clamp(p.z, b.minZ, b.maxZ));
    }
}
