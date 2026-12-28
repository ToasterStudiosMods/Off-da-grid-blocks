package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Weapons with their own attack range don't change how far away you can break a block. */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Shadow public HitResult hitResult;

    @ModifyExpressionValue(method = "startAttack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/component/AttackRange;isInRange(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/phys/Vec3;)Z"))
    private boolean offgridblocks$breakAtBlockReach(boolean original) {
        return original || hitResult instanceof EntityHitResult e && e.getEntity() instanceof OffGridBlockEntity;
    }
}
