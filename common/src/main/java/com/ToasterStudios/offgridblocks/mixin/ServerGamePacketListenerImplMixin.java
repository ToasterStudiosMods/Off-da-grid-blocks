package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.entity.OffGridReach;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    /** Servers kick players who hover. Standing on an off-grid block isn't hovering. */
    @ModifyReturnValue(method = "noBlocksAround", at = @At("RETURN"))
    private boolean offgridblocks$standingOnOffGridBlock(boolean original, Entity entity) {
        return original && !TiltedCollisions.overlaps(entity.level(), entity,
                entity.getBoundingBox().inflate(0.0625).expandTowards(0.0, -0.55, 0.0));
    }

    /** Breaking an off-grid block is checked against block reach, whatever is in the player's hand. */
    @WrapOperation(method = "handleAttack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;isWithinAttackRange(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/phys/AABB;D)Z"))
    private boolean offgridblocks$breakReach(ServerPlayer player, ItemStack weapon, AABB bounds, double slack,
                                             Operation<Boolean> original, @Local Entity target) {
        if (target instanceof OffGridBlockEntity block) return OffGridReach.canReach(player, block, OffGridReach.SERVER_SLACK);
        return original.call(player, weapon, bounds, slack);
    }

    /** So is using one, or placing against it. */
    @WrapOperation(method = "handleInteract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;isWithinEntityInteractionRange(Lnet/minecraft/world/phys/AABB;D)Z"))
    private boolean offgridblocks$useReach(ServerPlayer player, AABB bounds, double slack,
                                           Operation<Boolean> original, @Local Entity target) {
        if (target instanceof OffGridBlockEntity block) return OffGridReach.canReach(player, block, OffGridReach.SERVER_SLACK);
        return original.call(player, bounds, slack);
    }
}
