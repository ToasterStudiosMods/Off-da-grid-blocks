package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.entity.OffGridReach;
import com.ToasterStudios.offgridblocks.placement.ShadowBlockArea;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerEntity.class)
public abstract class PlayerEntityMixin {
    /**
     * Container screens (chest, furnace, etc.) check every tick that the player is still near the block.
     * The real block behind an off-grid one sits in the hidden region, so that check always passes there.
     */
    @ModifyReturnValue(method = "canInteractWithBlockAt", at = @At("RETURN"))
    private boolean offgridblocks$reachHiddenRegion(boolean original, BlockPos pos, double additionalRange) {
        return original || ShadowBlockArea.isShadowPos(pos);
    }

    /** Off-grid blocks are in reach from as far away as normal blocks. */
    @ModifyReturnValue(method = "canInteractWithEntity", at = @At("RETURN"))
    private boolean offgridblocks$blockReach(boolean original, Entity entity, double slack) {
        if (!(entity instanceof OffGridBlockEntity block)) return original;
        return OffGridReach.canReach((PlayerEntity) (Object) this, block, Math.min(slack, OffGridReach.SERVER_SLACK));
    }

    /** Sneaking must stop at the real edge of a tilted block, and not mid-air next to it. */
    @ModifyReturnValue(method = "isSpaceAroundPlayerEmpty", at = @At("RETURN"))
    private boolean offgridblocks$sneakOnTiltedBlocks(boolean original, double x, double z, float height) {
        if (!original) return false;
        PlayerEntity self = (PlayerEntity) (Object) this;
        // A side wall leaning out below the edge would also be in the way, but you'd slide off it.
        return !TiltedCollisions.hasFooting(self.getWorld(), self, self.getBoundingBox().offset(x, 0, z), height + 1.0e-4);
    }

    /** Don't stand up into a tilted block overhead. */
    @ModifyReturnValue(method = "canChangeIntoPose", at = @At("RETURN"))
    private boolean offgridblocks$fitUnderTiltedBlocks(boolean original, EntityPose pose) {
        if (!original) return false;
        PlayerEntity self = (PlayerEntity) (Object) this;
        return !TiltedCollisions.overlaps(self.getWorld(), self,
                self.getDimensions(pose).getBoxAt(self.getPos()).contract(1.0e-7));
    }
}
