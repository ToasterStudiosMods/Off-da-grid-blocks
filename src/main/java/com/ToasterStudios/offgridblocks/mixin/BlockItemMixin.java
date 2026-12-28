package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.placement.OffGridPlacement;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replace vanilla block placement with off-grid placement.
 *
 * BlockItem#useOnBlock is only called after Block#onUse passes (e.g. clicking a chest still opens it
 * because Chest's onUse consumes the action before BlockItem.useOnBlock runs). So this mixin
 * only fires when vanilla would actually place a block, which is exactly when we want to substitute.
 */
@Mixin(BlockItem.class)
public class BlockItemMixin {

    @Inject(method = "useOnBlock", at = @At("HEAD"), cancellable = true)
    private void offgridblocks$offGridPlace(ItemUsageContext context, CallbackInfoReturnable<ActionResult> cir) {
        PlayerEntity player = context.getPlayer();
        if (player == null) return;
        World world = context.getWorld();

        // Client-side: short-circuit with a success result so the hand swings and prediction is happy.
        if (world.isClient) {
            cir.setReturnValue(ActionResult.SUCCESS);
            return;
        }
        if (!(world instanceof ServerWorld serverWorld)) return;

        BlockItem self = (BlockItem) (Object) this;
        ItemStack stack = context.getStack();

        boolean placed = OffGridPlacement.place(
                serverWorld,
                player,
                self.getBlock().getDefaultState(),
                context.getHitPos(),
                Vec3d.of(context.getSide().getVector())
        );

        if (placed && !player.getAbilities().creativeMode) {
            stack.decrement(1);
        }

        cir.setReturnValue(ActionResult.SUCCESS);
    }
}
