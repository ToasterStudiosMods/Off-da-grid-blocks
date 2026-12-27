package com.ToasterStudios.offgridblocks.fabric;

import com.ToasterStudios.offgridblocks.client.OffGridBlockEntityRenderer;
import com.ToasterStudios.offgridblocks.entity.ModEntities;
import com.ToasterStudios.offgridblocks.entity.OffGridBlockEntity;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;

public class OffGridBlocksFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ResourceKey<EntityRendererProvider<?>> key =
                ResourceKey.create(ClientRegistries.ENTITY_RENDERER, ModEntities.OFF_GRID_BLOCK_ID);
        EntityRendererProvider<OffGridBlockEntity> provider = OffGridBlockEntityRenderer::new;
        Registry.register(BuiltInClientRegistries.ENTITY_RENDERER, key, provider);
    }
}
