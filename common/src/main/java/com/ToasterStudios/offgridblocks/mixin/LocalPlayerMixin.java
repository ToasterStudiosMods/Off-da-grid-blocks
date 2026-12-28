package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The crosshair picks off-grid blocks up to block reach. Vanilla looks that far, then drops entities past 3 blocks. */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @WrapOperation(method = "pick(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;filterHitResult(Lnet/minecraft/world/phys/HitResult;Lnet/minecraft/world/phys/Vec3;D)Lnet/minecraft/world/phys/HitResult;"))
    private static HitResult offgridblocks$blockReach(HitResult hit, Vec3 from, double range, Operation<HitResult> original,
                                                      @Local(argsOnly = true, ordinal = 0) double blockRange) {
        boolean offGrid = hit instanceof EntityHitResult e && e.getEntity() instanceof OffGridBlockEntity;
        return original.call(hit, from, offGrid ? blockRange : range);
    }
}
