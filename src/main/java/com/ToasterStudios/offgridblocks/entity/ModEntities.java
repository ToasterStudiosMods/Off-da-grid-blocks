package com.ToasterStudios.offgridblocks.entity;

import com.ToasterStudios.offgridblocks.OffGridBlocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

public final class ModEntities {

    private ModEntities() {}

    public static final EntityType<OffGridBlockEntity> OFF_GRID_BLOCK =
            Registry.register(
                    Registries.ENTITY_TYPE,
                    Identifier.of(OffGridBlocks.MOD_ID, "off_grid_block"),
                    EntityType.Builder.create(OffGridBlockEntity::new, SpawnGroup.MISC)
                            .dimensions(1.0f, 1.0f)
                            .makeFireImmune()
                            .maxTrackingRange(10)
                            .trackingTickInterval(3)
                            .build("off_grid_block")
            );

    public static void register() {
        // Class-load trigger; the static field above handles registration.
    }
}
