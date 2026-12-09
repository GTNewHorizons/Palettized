package com.gtnewhorizons.palettized;

import com.falsepattern.endlessids.config.GeneralConfig;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

@Mod(
    modid = Palettized.MODID,
    version = Tags.VERSION,
    name = "Palettized",
    acceptedMinecraftVersions = "[1.7.10]",
    dependencies = "required-after:chunkapi@[0.8.4,);required-after:endlessids@[1.7.4,)")
public class Palettized {

    public static final String MODID = "palettized";

    /** @throws IllegalStateException if the {@code extendBlockItem} setting of EndlessIDs is off */
    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // with the setting off, EndlessIDs doesn't add its block access to sections, and ChunkAPI saves sections from
        // the vanilla block arrays that the palettes replace
        if (!GeneralConfig.extendBlockItem) {
            throw new IllegalStateException(
                "Palettized needs the extendBlockItem setting of EndlessIDs (expected extendBlockItem=true in the config of EndlessIDs)");
        }
    }
}
