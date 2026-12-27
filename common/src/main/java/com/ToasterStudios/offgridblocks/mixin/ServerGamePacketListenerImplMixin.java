package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Servers kick players who hover. Standing on an off-grid block isn't hovering. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @ModifyReturnValue(method = "noBlocksAround", at = @At("RETURN"))
    private boolean offgridblocks$standingOnOffGridBlock(boolean original, Entity entity) {
        return original && !TiltedCollisions.overlaps(entity.level(), entity,
                entity.getBoundingBox().inflate(0.0625).expandTowards(0.0, -0.55, 0.0));
    }
}
