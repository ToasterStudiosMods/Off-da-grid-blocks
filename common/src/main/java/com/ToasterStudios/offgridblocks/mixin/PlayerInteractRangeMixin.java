package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.placement.ShadowBlockArea;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Container screen handlers (chest, furnace, etc.) call
 * {@code player.canInteractWithBlockAt(pos, 4.0)} every tick to decide whether to keep the menu
 * open. For off-grid blocks our shadow position is millions of blocks away from the player, so
 * the distance check fails and the screen closes one tick after it opens.
 *
 * This mixin force-returns true whenever the queried position is inside the shadow region, so
 * any screen anchored to a shadow block stays open as long as the player wants it open.
 */
@Mixin(PlayerEntity.class)
public class PlayerInteractRangeMixin {

    @Inject(method = "canInteractWithBlockAt", at = @At("HEAD"), cancellable = true)
    private void offgridblocks$bypassShadowDistance(BlockPos pos, double additionalRange,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (ShadowBlockArea.isShadowPos(pos)) {
            cir.setReturnValue(true);
        }
    }
}
