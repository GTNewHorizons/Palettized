package com.armisael.palettized.api;

import java.io.File;
import java.io.IOException;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.ChunkCoordIntPair;

import com.armisael.palettized.world.ChunkStorage;

/**
 * {@code PalettizedChunks} reads the saved chunks of a running server for mods that read region files without
 * Palettized. Any thread may call these methods.
 *
 * <p>
 * A dimension folder is {@code WorldServer.getChunkSaveLocation()}: the world's folder for the Overworld, or the
 * dimension's folder in the world's folder.
 */
public final class PalettizedChunks {

    private PalettizedChunks() {}

    /** @throws IOException if the file of the chunk can't be read */
    public static boolean isChunkSaved(File dimensionFolder, int chunkX, int chunkZ) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .hasChunk(chunkX, chunkZ);
    }

    /**
     * Returns the NBT of a saved chunk, in the layout of a region file. {@link PalettizedSections} reads the blocks of
     * each tag in {@code Level.Sections}.
     *
     * @return {@code null} when the chunk isn't saved
     * @throws IOException if the chunk is damaged
     */
    @Nullable
    public static NBTTagCompound readChunk(File dimensionFolder, int chunkX, int chunkZ) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readChunk(chunkX, chunkZ);
    }

    /** Returns the position of each saved chunk of the dimension. */
    public static List<ChunkCoordIntPair> listChunks(File dimensionFolder) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .listChunks();
    }
}
