package com.ToasterStudios.offgridblocks.neoforge;

import com.ToasterStudios.offgridblocks.OffGridBlocks;
import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.rail.OffGridRails;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

@Mod(OffGridBlocks.MOD_ID)
public class OffGridBlocksNeoForge {
    public OffGridBlocksNeoForge(IEventBus modBus) {
        modBus.addListener((RegisterEvent event) ->
                event.register(Registries.ENTITY_TYPE, ModEntities.OFF_GRID_BLOCK_ID, ModEntities::create));
        NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event) -> {
            if (event.getLevel() instanceof ServerLevel level) OffGridRails.tickLevel(level);
        });
        OffGridBlocks.LOGGER.info("Off Grid Blocks initialized.");
    }
}
