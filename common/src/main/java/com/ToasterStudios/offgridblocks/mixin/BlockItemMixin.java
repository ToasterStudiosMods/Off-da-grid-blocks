package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replace vanilla block placement with off-grid placement.
 *
 * BlockItem#useOn is only called after the clicked block has passed (e.g. clicking a chest still opens
 * it, because that consumes the click first). So this only fires when vanilla would actually place a
 * block, which is exactly when we want to substitute.
 */
@Mixin(BlockItem.class)
public abstract class BlockItemMixin {
    @Inject(method = "useOn", at = @At("HEAD"), cancellable = true)
    private void offgridblocks$offGridPlace(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        Player player = context.getPlayer();
        if (player == null) return;
        // The client just swings the hand; the server does the placing.
        if (context.getLevel() instanceof ServerLevel level) {
            boolean placed = OffGridPlacement.place(level, player,
                    ((BlockItem) (Object) this).getBlock().defaultBlockState(),
                    context.getClickLocation(), context.getClickedFace().getUnitVec3());
            if (placed && !player.hasInfiniteMaterials()) context.getItemInHand().shrink(1);
        }
        cir.setReturnValue(InteractionResult.SUCCESS);
    }
}
