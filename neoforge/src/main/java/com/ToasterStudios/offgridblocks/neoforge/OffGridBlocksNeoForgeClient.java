package com.ToasterStudios.offgridblocks.neoforge;

import com.ToasterStudios.offgridblocks.OffGridBlocks;
import com.ToasterStudios.offgridblocks.client.OffGridBlockEntityRenderer;
import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.registries.RegisterEvent;

@Mod(value = OffGridBlocks.MOD_ID, dist = Dist.CLIENT)
public class OffGridBlocksNeoForgeClient {
    public OffGridBlocksNeoForgeClient(IEventBus modBus) {
        modBus.addListener((RegisterEvent event) -> event.register(ClientRegistries.ENTITY_RENDERER,
                ModEntities.OFF_GRID_BLOCK_ID,
                () -> (EntityRendererProvider<OffGridBlockEntity>) OffGridBlockEntityRenderer::new));
    }
}
