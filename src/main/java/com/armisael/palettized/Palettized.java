package com.armisael.palettized;

import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.armisael.palettized.config.WorldFormatConfig;
import com.armisael.palettized.section.PalettizedBlockManager;
import com.armisael.palettized.state.SavedValueNumbers;
import com.armisael.palettized.state.StateStorage;
import com.armisael.palettized.world.ChunkStorage;
import com.falsepattern.chunk.api.DataRegistry;
import com.falsepattern.endlessids.config.GeneralConfig;
import com.github.luben.zstd.util.Native;
import com.gtnewhorizon.gtnhlib.config.ConfigurationManager;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerAboutToStartEvent;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.event.FMLServerStoppedEvent;
import cpw.mods.fml.common.network.NetworkCheckHandler;
import cpw.mods.fml.relauncher.Side;

@Mod(
    modid = Palettized.MODID,
    version = Tags.VERSION,
    name = "Palettized",
    acceptedMinecraftVersions = "[1.7.10]",
    dependencies = """
        required-after:chunkapi@[0.8.4,);
        required-after:endlessids@[1.7.4,);
        required-after:gtnhlib@[0.12.24,);
        """)
public class Palettized {

    public static final String MODID = "palettized";
    public static final Logger LOG = LogManager.getLogger("Palettized");

    // the chunk and block change packets of both sides are in Palettized's format, and FML accepts a server without
    // the mod by default
    @NetworkCheckHandler
    public boolean isRemoteCompatible(Map<String, String> remoteVersions, Side side) {
        return Tags.VERSION.equals(remoteVersions.get(MODID));
    }

    /**
     * @throws IllegalStateException if the {@code extendBlockItem} or {@code extendBiome} setting of EndlessIDs is off,
     *                               or zstd-jni doesn't load
     */
    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        ConfigurationManager.registerConfig(WorldFormatConfig.class);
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
        // a chunk save would fail on the file IO thread, after the world is loaded
        try {
            Native.load();
        } catch (UnsatisfiedLinkError | NoClassDefFoundError error) {
            throw new IllegalStateException(
                "Palettized needs zstd-jni to save chunks (expected a GTNHLib version that has zstd-jni)",
                error);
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

    // FML doesn't call `PalettizedCoreContainer.readData()` for a new dedicated server world
    @Mod.EventHandler
    public void serverAboutToStart(FMLServerAboutToStartEvent event) {
        SavedValueNumbers.loadWorld(new NBTTagCompound());
    }

    // a chunk saved before level.dat could have numbers that the saved table doesn't have. The server saves chunks from
    // the first tick on, after this event
    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (SavedValueNumbers.hasTableGrown()) {
            WorldServer overworld = DimensionManager.getWorld(0);
            overworld.getSaveHandler()
                .saveWorldInfo(overworld.getWorldInfo());
        }
    }

    // the client writes the level.dat of a new singleplayer world before that world's server starts. The game can exit
    // or load another world after this event
    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        // closeAll() can retry failed saves, and a save reads the numbers of the saved values
        ChunkStorage.closeAll();
        SavedValueNumbers.unloadWorld();
    }
}
