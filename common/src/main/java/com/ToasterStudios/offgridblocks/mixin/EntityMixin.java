package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Near an off-grid block, movement goes through the tilted collision code. Everywhere else it's untouched. */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @WrapMethod(method = "collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;")
    private Vec3 offgridblocks$collide(Vec3 movement, Operation<Vec3> original) {
        Vec3 allowed = TiltedCollisions.collide((Entity) (Object) this, movement);
        return allowed != null ? allowed : original.call(movement);
    }
}
