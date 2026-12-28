package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.Predicate;

/** The crosshair and projectiles hit off-grid blocks on their real, tilted faces. */
@Mixin(ProjectileUtil.class)
public abstract class ProjectileUtilMixin {
    @WrapMethod(method = "raycast(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Box;Ljava/util/function/Predicate;D)Lnet/minecraft/util/hit/EntityHitResult;")
    private static EntityHitResult offgridblocks$crosshair(Entity except, Vec3d from, Vec3d to, Box box,
                                                           Predicate<Entity> filter, double maxDistanceSquared,
                                                           Operation<EntityHitResult> original) {
        EntityHitResult other = original.call(except, from, to, box, TiltedCollisions.notOffGrid(filter), maxDistanceSquared);
        return TiltedCollisions.nearest(except.getWorld(), except, from, to, box, filter, maxDistanceSquared, other);
    }

    @WrapMethod(method = "getEntityCollision(Lnet/minecraft/world/World;Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Box;Ljava/util/function/Predicate;F)Lnet/minecraft/util/hit/EntityHitResult;")
    private static EntityHitResult offgridblocks$projectile(World world, Entity source, Vec3d from, Vec3d to, Box box,
                                                            Predicate<Entity> filter, float margin,
                                                            Operation<EntityHitResult> original) {
        EntityHitResult other = original.call(world, source, from, to, box, TiltedCollisions.notOffGrid(filter), margin);
        return TiltedCollisions.nearest(world, source, from, to, box, filter, Double.MAX_VALUE, other);
    }
}
