package com.ToasterStudios.offgridblocks.autotest;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Display;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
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
    final List<AABB> boxes;

    Truth(Display.BlockDisplay display) {
        Vec3 at = display.position();
        toWorld = new Matrix4d().translation(at.x, at.y, at.z)
                .mul(new Matrix4d(display.renderState().transformation().get(1f).getMatrix()));
        toBlock = new Matrix4d(toWorld).invert();
        BlockState state = display.blockRenderState().blockState();
        shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        boxes = shape.toAabbs();
    }

    Vec3 world(double x, double y, double z) {
        Vector3d v = toWorld.transformPosition(new Vector3d(x, y, z));
        return new Vec3(v.x, v.y, v.z);
    }

    Vec3 block(Vec3 p) {
        Vector3d v = toBlock.transformPosition(new Vector3d(p.x, p.y, p.z));
        return new Vec3(v.x, v.y, v.z);
    }

    /** Where vanilla's own ray test says a line meets the drawn block, or null. */
    Vec3 clip(Vec3 from, Vec3 to) {
        BlockHitResult hit = shape.clip(block(from), block(to), BlockPos.ZERO);
        return hit == null ? null : world(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
    }

    /** Distance between an upright box and the drawn block, by projecting back and forth between the two. */
    double distance(AABB box) {
        double best = Double.MAX_VALUE;
        for (AABB part : boxes) {
            Vec3 p = box.getCenter();
            double d = Double.MAX_VALUE;
            for (int i = 0; i < 4000; i++) {
                Vec3 q = clamp(block(p), part);
                q = world(q.x, q.y, q.z);
                Vec3 next = clamp(q, box);
                d = q.distanceTo(next);
                if (d < 1.0e-9 || next.distanceToSqr(p) < 1.0e-20) break;
                p = next;
            }
            best = Math.min(best, d);
        }
        return best;
    }

    /** How far an upright box is sunk into the drawn block: the least it must shrink by to be clear. */
    double depth(AABB box) {
        double[] steps = {2.0e-4, 1.0e-3, 5.0e-3, 0.02, 0.05, 0.1, 0.2};
        for (double s : steps) if (distance(box.deflate(s)) > s * 0.2) return s;
        return 1;
    }

    private static Vec3 clamp(Vec3 p, AABB b) {
        return new Vec3(Math.clamp(p.x, b.minX, b.maxX), Math.clamp(p.y, b.minY, b.maxY), Math.clamp(p.z, b.minZ, b.maxZ));
    }
}
