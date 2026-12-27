package com.ToasterStudios.offgridblocks.entity;

import com.ToasterStudios.offgridblocks.OffGridBlocks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class ModEntities {
    public static final Identifier OFF_GRID_BLOCK_ID = OffGridBlocks.id("off_grid_block");
    public static final ResourceKey<EntityType<?>> OFF_GRID_BLOCK_KEY =
            ResourceKey.create(Registries.ENTITY_TYPE, OFF_GRID_BLOCK_ID);

    /** Set by {@link #create()}, which each loader calls while it registers entity types. */
    public static EntityType<OffGridBlockEntity> OFF_GRID_BLOCK;

    private ModEntities() {}

    public static EntityType<OffGridBlockEntity> create() {
        OFF_GRID_BLOCK = EntityType.Builder.<OffGridBlockEntity>of(OffGridBlockEntity::new, MobCategory.MISC)
                .sized(1.0f, 1.0f)
                .fireImmune()
                .noLootTable()
                .clientTrackingRange(10)
                .updateInterval(3)
                .build(OFF_GRID_BLOCK_KEY);
        return OFF_GRID_BLOCK;
    }
}
