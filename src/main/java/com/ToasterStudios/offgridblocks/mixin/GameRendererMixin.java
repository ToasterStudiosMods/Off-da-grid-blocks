package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The crosshair picks off-grid blocks up to block reach. Vanilla looks that far, then drops entities past 3 blocks. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @WrapOperation(method = "findCrosshairTarget", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/GameRenderer;ensureTargetInRange(Lnet/minecraft/util/hit/HitResult;Lnet/minecraft/util/math/Vec3d;D)Lnet/minecraft/util/hit/HitResult;"))
    private HitResult offgridblocks$blockReach(HitResult hit, Vec3d from, double range, Operation<HitResult> original,
                                               @Local(argsOnly = true, ordinal = 0) double blockRange) {
        boolean offGrid = hit instanceof EntityHitResult e && e.getEntity() instanceof OffGridBlockEntity;
        return original.call(hit, from, offGrid ? blockRange : range);
    }
}
