package com.ToasterStudios.offgridblocks.autotest.mixin;

import net.minecraft.server.network.ServerPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerPlayNetworkHandler.class)
public interface FloatingTicksAccessor {
    @Accessor("floatingTicks")
    int offgridtest$floatingTicks();
}
