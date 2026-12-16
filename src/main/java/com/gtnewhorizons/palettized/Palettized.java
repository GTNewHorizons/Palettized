package com.gtnewhorizons.palettized;

import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.falsepattern.chunk.api.DataRegistry;
import com.falsepattern.endlessids.config.GeneralConfig;
import com.gtnewhorizons.palettized.section.PalettizedBlockManager;
import com.gtnewhorizons.palettized.state.StateStorage;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.network.NetworkCheckHandler;
import cpw.mods.fml.relauncher.Side;

@Mod(
    modid = Palettized.MODID,
    version = Tags.VERSION,
    name = "Palettized",
    acceptedMinecraftVersions = "[1.7.10]",
    dependencies = "required-after:chunkapi@[0.8.4,);required-after:endlessids@[1.7.4,);required-after:gtnhlib")
public class Palettized {

    public static final String MODID = "palettized";
    public static final Logger LOG = LogManager.getLogger(MODID);

    // the chunk and block change packets of both sides are in Palettized's format, and FML accepts a server without
    // the mod by default
    @NetworkCheckHandler
    public boolean isRemoteCompatible(Map<String, String> remoteVersions, Side side) {
        return Tags.VERSION.equals(remoteVersions.get(MODID));
    }

    /**
     * @throws IllegalStateException if the {@code extendBlockItem} or {@code extendBiome} setting of EndlessIDs is off
     */
    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        StateStorage.register();
        // with the setting off, EndlessIDs doesn't add its block access to sections, and ChunkAPI saves sections from
        // the vanilla block arrays that the palettes replace
        if (!GeneralConfig.extendBlockItem) {
            throw new IllegalStateException(
                "Palettized needs the extendBlockItem setting of EndlessIDs (expected extendBlockItem=true in the config of EndlessIDs)");
        }
        // with the setting off, chunk generators write vanilla's biome array. The palettes don't read that array
        if (!GeneralConfig.extendBiome) {
            throw new IllegalStateException(
                "Palettized needs the extendBiome setting of EndlessIDs (expected extendBiome=true in the config of EndlessIDs)");
        }
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        DataRegistry.registerDataManager(new PalettizedBlockManager());
    }

    // ChunkAPI accepts `disableDataManager()` only in postInit. A world saved without Palettized lists these managers,
    // so ChunkAPI shows its warning and backs the world up on the first load with Palettized
    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        final String ENDLESS_IDS = "endlessids";
        final String MINECRAFT = "minecraft";
        DataRegistry.disableDataManager(ENDLESS_IDS, "blockid");
        DataRegistry.disableDataManager(ENDLESS_IDS, "metadata");
        DataRegistry.disableDataManager(ENDLESS_IDS, "biome");
        DataRegistry.disableDataManager(MINECRAFT, "blocklight");
        DataRegistry.disableDataManager(MINECRAFT, "skylight");
    }
}
