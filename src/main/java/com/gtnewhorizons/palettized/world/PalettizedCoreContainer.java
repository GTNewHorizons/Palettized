package com.gtnewhorizons.palettized.world;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.storage.SaveHandler;
import net.minecraft.world.storage.WorldInfo;

import com.google.common.eventbus.EventBus;
import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.Tags;
import com.gtnewhorizons.palettized.state.BlockStates;

import cpw.mods.fml.common.DummyModContainer;
import cpw.mods.fml.common.LoadController;
import cpw.mods.fml.common.ModMetadata;
import cpw.mods.fml.common.WorldAccessContainer;
import cpw.mods.fml.common.versioning.ArtifactVersion;
import cpw.mods.fml.common.versioning.DefaultArtifactVersion;

/**
 * Signs level.dat once the world's sections have palettes. When a world loads without the signature,
 * {@link WorldConversion} rewrites the world before a chunk loads.
 */
public class PalettizedCoreContainer extends DummyModContainer implements WorldAccessContainer {

    private static final String FORMAT_TAG = "format";
    private static final String SIGNATURE = "palettized";

    // the worlds of this session whose pass failed. Their level.dat stays unsigned, so the next load runs the pass
    // again
    private final Set<SaveHandler> unconvertedWorlds = Collections.newSetFromMap(new WeakHashMap<>());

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

    // FML calls readData() in the order of the mod list, and the dependency puts this container after ChunkAPI's.
    // ChunkAPI's readData() backs up a world with changed managers, so the backup has the world before the pass
    @Override
    public List<ArtifactVersion> getDependencies() {
        return Collections.singletonList(new DefaultArtifactVersion("chunkapicore", true));
    }

    @Override
    public void readData(SaveHandler handler, WorldInfo info, Map<String, NBTBase> propertyMap, NBTTagCompound tag) {
        // in memory, a section of more than 256 states stores 16-bit state IDs while the game has up to 65536 states
        Palettized.LOG.info("states.count states={}", BlockStates.getStateCount());
        if (SIGNATURE.equals(tag.getString(FORMAT_TAG))) {
            return;
        }
        Path saveDirectory = handler.getWorldDirectory()
            .toPath();
        if (!WorldConversion.convert(saveDirectory)
            .isComplete()) {
            unconvertedWorlds.add(handler);
        }
    }

    // a new world doesn't have a level.dat to read, and the managers save the new world's sections with palettes
    @Override
    public NBTTagCompound getDataForWriting(SaveHandler handler, WorldInfo info) {
        NBTTagCompound tag = new NBTTagCompound();
        if (!unconvertedWorlds.contains(handler)) {
            tag.setString(FORMAT_TAG, SIGNATURE);
        }
        return tag;
    }
}
