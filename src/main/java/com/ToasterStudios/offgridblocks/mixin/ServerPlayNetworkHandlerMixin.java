package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.entity.OffGridReach;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.entity.Entity;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Box;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayNetworkHandler.class)
public abstract class ServerPlayNetworkHandlerMixin {
    /** Servers kick players who hover. Standing on an off-grid block isn't hovering. */
    @ModifyReturnValue(method = "isEntityOnAir", at = @At("RETURN"))
    private boolean offgridblocks$standingOnOffGridBlock(boolean original, Entity entity) {
        return original && !TiltedCollisions.overlaps(entity.getWorld(), entity,
                entity.getBoundingBox().expand(0.0625).stretch(0.0, -0.55, 0.0));
    }

    /** Breaking, using or placing against an off-grid block is checked against block reach. */
    @WrapOperation(method = "onPlayerInteractEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerPlayerEntity;canInteractWithEntityIn(Lnet/minecraft/util/math/Box;D)Z"))
    private boolean offgridblocks$blockReach(ServerPlayerEntity player, Box bounds, double slack,
                                             Operation<Boolean> original, @Local Entity target) {
        if (target instanceof OffGridBlockEntity block) return OffGridReach.canReach(player, block, OffGridReach.SERVER_SLACK);
        return original.call(player, bounds, slack);
    }
}
