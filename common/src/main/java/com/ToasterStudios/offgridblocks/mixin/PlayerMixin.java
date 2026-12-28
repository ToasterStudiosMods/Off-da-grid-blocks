package com.ToasterStudios.offgridblocks.mixin;

import com.ToasterStudios.offgridblocks.collision.TiltedCollisions;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import com.ToasterStudios.offgridblocks.entity.OffGridReach;
import com.ToasterStudios.offgridblocks.placement.ShadowBlockArea;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
public abstract class PlayerMixin {
    /**
     * Container menus (chest, furnace, etc.) check every tick that the player is still near the block.
     * The real block behind an off-grid one sits in the hidden region, so that check always passes there.
     */
    @ModifyReturnValue(method = "isWithinBlockInteractionRange", at = @At("RETURN"))
    private boolean offgridblocks$reachHiddenRegion(boolean original, BlockPos pos, double buffer) {
        return original || ShadowBlockArea.isShadowPos(pos);
    }

    /** Using and picking off-grid blocks works from as far away as it does for normal blocks. */
    @ModifyReturnValue(method = "isWithinEntityInteractionRange(Lnet/minecraft/world/entity/Entity;D)Z", at = @At("RETURN"))
    private boolean offgridblocks$blockReach(boolean original, Entity entity, double slack) {
        if (!(entity instanceof OffGridBlockEntity block)) return original;
        return OffGridReach.canReach((Player) (Object) this, block, Math.min(slack, OffGridReach.SERVER_SLACK));
    }

    /** Sneaking must stop at the real edge of a tilted block, and not mid-air next to it. */
    @ModifyReturnValue(method = "canFallAtLeast", at = @At("RETURN"))
    private boolean offgridblocks$sneakOnTiltedBlocks(boolean original, double x, double z, double height) {
        if (!original) return false;
        Player self = (Player) (Object) this;
        // A side wall leaning out below the edge would also be in the way, but you'd slide off it.
        return !TiltedCollisions.hasFooting(self.level(), self, self.getBoundingBox().move(x, 0, z), height + 1.0e-4);
    }

    /** Don't stand up into a tilted block overhead. */
    @ModifyReturnValue(method = "canPlayerFitWithinBlocksAndEntitiesWhen", at = @At("RETURN"))
    private boolean offgridblocks$fitUnderTiltedBlocks(boolean original, Pose pose) {
        if (!original) return false;
        Player self = (Player) (Object) this;
        return !TiltedCollisions.overlaps(self.level(), self,
                self.getDimensions(pose).makeBoundingBox(self.position()).deflate(1.0e-7));
    }
}
