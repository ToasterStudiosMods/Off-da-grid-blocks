package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.Contact;
import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/** The crosshair and projectiles hit off-grid blocks on their real, tilted faces. */
@Mixin(ProjectileUtil.class)
public abstract class ProjectileUtilMixin {
    @WrapMethod(method = "getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;")
    private static EntityHitResult offgridblocks$crosshair(Entity except, Vec3 from, Vec3 to, AABB box,
                                                           Predicate<Entity> filter, double maxDistanceSqr,
                                                           Operation<EntityHitResult> original) {
        EntityHitResult other = original.call(except, from, to, box, TiltedCollisions.notOffGrid(filter), maxDistanceSqr);
        return TiltedCollisions.nearest(except.level(), except, from, to, box, filter, maxDistanceSqr, other);
    }

    @WrapMethod(method = "getEntityHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;F)Lnet/minecraft/world/phys/EntityHitResult;")
    private static EntityHitResult offgridblocks$projectile(Level level, Entity source, Vec3 from, Vec3 to, AABB box,
                                                            Predicate<Entity> filter, float margin,
                                                            Operation<EntityHitResult> original) {
        EntityHitResult other = original.call(level, source, from, to, box, TiltedCollisions.notOffGrid(filter), margin);
        return TiltedCollisions.nearest(level, source, from, to, box, filter, Double.MAX_VALUE, other);
    }

    @WrapMethod(method = "getManyEntityHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;FLnet/minecraft/world/level/ClipContext$Block;ZZ)Ljava/util/Collection;")
    private static Collection<EntityHitResult> offgridblocks$piercing(Level level, Entity source, Vec3 from, Vec3 to, AABB box,
                                                                      Predicate<Entity> filter, float margin,
                                                                      ClipContext.Block clip, boolean a, boolean b,
                                                                      Operation<Collection<EntityHitResult>> original) {
        Collection<EntityHitResult> others = original.call(level, source, from, to, box,
                TiltedCollisions.notOffGrid(filter), margin, clip, a, b);
        List<EntityHitResult> all = null;
        for (OffGridBlockEntity block : level.getEntitiesOfClass(OffGridBlockEntity.class, box, filter)) {
            Contact hit = block.raycast(from, to);
            if (hit == null) continue;
            if (all == null) all = new ArrayList<>(others);
            all.add(new EntityHitResult(block, from.lerp(to, hit.time)));
        }
        return all != null ? all : others;
    }
}
