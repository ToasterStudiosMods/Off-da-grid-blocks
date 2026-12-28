package com.ToasterStudios.offgridblocks.entity;

import net.minecraft.entity.player.PlayerEntity;

/**
 * Off-grid blocks are entities, which survival players only reach from 3 blocks away. They should feel
 * like blocks, so they use the player's block reach instead. Other entities keep their own.
 */
public final class OffGridReach {
    /** What vanilla's server allows on top when it checks a click on a block. */
    public static final double SERVER_SLACK = 1.0;

    private OffGridReach() {}

    /** Same test as vanilla's {@code canInteractWithBlockAt}, on the box around the tilted block. */
    public static boolean canReach(PlayerEntity player, OffGridBlockEntity block, double slack) {
        double reach = player.getBlockInteractionRange() + slack;
        return !block.isRemoved() && block.getBoundingBox().squaredMagnitude(player.getEyePos()) < reach * reach;
    }
}
