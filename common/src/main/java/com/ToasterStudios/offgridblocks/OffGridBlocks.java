package com.ToasterStudios.offgridblocks;

import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Things both loaders share. The entry points are in the fabric/ and neoforge/ projects. */
public final class OffGridBlocks {
    public static final String MOD_ID = "offgridblocks";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private OffGridBlocks() {}

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }
}
