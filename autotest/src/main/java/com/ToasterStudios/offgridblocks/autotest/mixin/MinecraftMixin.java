package com.ToasterStudios.offgridblocks.autotest.mixin;

import com.ToasterStudios.offgridblocks.autotest.AutoTest;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin implements AutoTest.Hooks {
    @Shadow private void pick(float partialTicks) {}

    @Override
    public void offgridtest$pick() {
        pick(1.0f);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void offgridtest$tick(CallbackInfo ci) {
        AutoTest.onClientTick((Minecraft) (Object) this);
    }
}
