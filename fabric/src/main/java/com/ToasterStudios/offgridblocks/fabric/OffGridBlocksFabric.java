package com.ToasterStudios.offgridblocks.fabric;

import com.ToasterStudios.offgridblocks.OffGridBlocks;
import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.rail.OffGridRails;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;

public class OffGridBlocksFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.ENTITY_TYPE, ModEntities.OFF_GRID_BLOCK_KEY, ModEntities.create());
        ServerTickEvents.END_LEVEL_TICK.register(OffGridRails::tickLevel);
        OffGridBlocks.LOGGER.info("Off Grid Blocks initialized.");
    }
}
