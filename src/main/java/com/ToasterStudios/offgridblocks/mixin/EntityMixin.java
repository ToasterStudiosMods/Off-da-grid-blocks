package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;

/** Near an off-grid block, movement goes through the tilted collision code. Everywhere else it's untouched. */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @WrapMethod(method = "adjustMovementForCollisions(Lnet/minecraft/util/math/Vec3d;)Lnet/minecraft/util/math/Vec3d;")
    private Vec3d offgridblocks$collide(Vec3d movement, Operation<Vec3d> original) {
        Vec3d allowed = TiltedCollisions.collide((Entity) (Object) this, movement);
        return allowed != null ? allowed : original.call(movement);
    }
}
