package com.gtnewhorizons.palettized;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.falsepattern.chunk.api.DataRegistry;
import com.falsepattern.endlessids.config.GeneralConfig;
import com.gtnewhorizons.palettized.section.PalettizedBlockManager;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

@Mod(
    modid = Palettized.MODID,
    version = Tags.VERSION,
    name = "Palettized",
    acceptedMinecraftVersions = "[1.7.10]",
    dependencies = "required-after:chunkapi@[0.8.4,);required-after:endlessids@[1.7.4,)")
public class Palettized {

    public static final String MODID = "palettized";
    public static final Logger LOG = LogManager.getLogger(MODID);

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

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        DataRegistry.registerDataManager(new PalettizedBlockManager());
    }

    // ChunkAPI accepts `disableDataManager()` only in postInit. A world saved by EndlessIDs lists the two managers, so
    // ChunkAPI shows its warning and backs the world up on the first load with Palettized
    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        final String ENDLESS_IDS = "endlessids";
        DataRegistry.disableDataManager(ENDLESS_IDS, "blockid");
        DataRegistry.disableDataManager(ENDLESS_IDS, "metadata");
    }
}
