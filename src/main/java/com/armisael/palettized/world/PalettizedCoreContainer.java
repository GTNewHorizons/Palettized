package com.armisael.palettized.world;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.StatCollector;
import net.minecraft.world.storage.SaveHandler;
import net.minecraft.world.storage.WorldInfo;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.Tags;
import com.armisael.palettized.api.IChunkConverter;
import com.armisael.palettized.api.PalettizedChunks;
import com.armisael.palettized.state.SavedValueNumbers;
import com.armisael.palettized.state.StateStorage;
import com.falsepattern.chunk.api.DataRegistry;
import com.google.common.eventbus.EventBus;

import cpw.mods.fml.common.DummyModContainer;
import cpw.mods.fml.common.LoadController;
import cpw.mods.fml.common.ModMetadata;
import cpw.mods.fml.common.StartupQuery;
import cpw.mods.fml.common.WorldAccessContainer;

/**
 * Signs level.dat after the world's conversion pass, and stores the table of {@link SavedValueNumbers} there. When a
 * world loads without the signature, {@link WorldConversion} converts the world to Palettized files before a chunk
 * loads. level.dat also lists the {@link IChunkConverter}s that ran on the world. A new converter runs on every chunk
 * of a world with the signature.
 */
public class PalettizedCoreContainer extends DummyModContainer implements WorldAccessContainer {

    private static final String FORMAT_TAG = "format";
    private static final String SIGNATURE = "palettized";
    private static final String SAVED_VALUES_TAG = "savedValues";
    private static final String CONVERTERS_TAG = "finishedConverters";

    public PalettizedCoreContainer() {
        super(createMetadata());
    }

    private static ModMetadata createMetadata() {
        ModMetadata metadata = new ModMetadata();
        metadata.modId = "palettizedcore";
        metadata.name = "Palettized Core";
        metadata.version = Tags.VERSION;
        metadata.parent = "palettized";
        return metadata;
    }

    @Override
    public boolean registerBus(EventBus bus, LoadController controller) {
        return true;
    }

    @Override
    public void readData(SaveHandler handler, WorldInfo info, Map<String, NBTBase> propertyMap, NBTTagCompound tag) {
        // in memory, a section of more than 256 states stores 16-bit state IDs while the game has up to 65536 states
        Palettized.LOG.info("states.count states={}", StateStorage.getStateCount());
        SavedValueNumbers.loadWorld(tag.getCompoundTag(SAVED_VALUES_TAG));
        Path saveDirectory = handler.getWorldDirectory()
            .toPath();
        int failedFiles = 0;
        NBTTagCompound finished = tag.getCompoundTag(CONVERTERS_TAG);
        List<IChunkConverter> newConverters = PalettizedChunks.getConverters()
            .stream()
            .filter(converter -> !finished.hasKey(converter.getName()))
            .collect(Collectors.toList());
        if (!SIGNATURE.equals(tag.getString(FORMAT_TAG))) {
            // an interrupted conversion leaves Palettized files whose chunks the converters changed. Don't run the
            // converters on those files again
            failedFiles += WorldConversion
                .convert(saveDirectory, DataRegistry.getRegisteredManagers(), PalettizedChunks.getConverters())
                .failedFiles();
        } else if (!newConverters.isEmpty()) {
            failedFiles += WorldConversion.convertSavedChunks(saveDirectory, newConverters)
                .failedFiles();
        }
        // the game would generate the chunks of a file that isn't converted again
        if (failedFiles > 0) {
            StartupQuery.notify(StatCollector.translateToLocalFormatted("palettized.conversion.failed", failedFiles));
            StartupQuery.abort();
        }
    }

    // a new world doesn't have a level.dat to read, and the game saves the new world's chunks in Palettized files
    @Override
    public NBTTagCompound getDataForWriting(SaveHandler handler, WorldInfo info) {
        WorldConversion.deleteMarker(
            handler.getWorldDirectory()
                .toPath());
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString(FORMAT_TAG, SIGNATURE);
        tag.setTag(SAVED_VALUES_TAG, SavedValueNumbers.writeTable());
        // a removed mod isn't listed, so its converter runs again if the mod is added back
        NBTTagCompound finished = new NBTTagCompound();
        for (IChunkConverter converter : PalettizedChunks.getConverters()) {
            finished.setBoolean(converter.getName(), true);
        }
        tag.setTag(CONVERTERS_TAG, finished);
        return tag;
    }
}
