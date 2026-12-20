package com.armisael.palettized.api;

import java.io.File;
import java.io.IOException;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;

import com.armisael.palettized.world.ChunkStorage;

/**
 * {@code PalettizedChunks} reads the saved chunks of a running server for mods that read region files without
 * Palettized, and reads and writes a chunk by column and section for mods that save that way. Any thread may call
 * these methods.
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

    /**
     * Returns the NBT of a saved chunk without its sections, entities, tile entities and tile ticks.
     *
     * @return {@code null} when the chunk isn't saved
     * @throws IOException if the chunk is damaged
     */
    @Nullable
    public static NBTTagCompound readColumn(File dimensionFolder, int chunkX, int chunkZ) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readColumn(chunkX, chunkZ);
    }

    /**
     * Saves the NBT of a chunk without its sections, which makes the chunk saved. {@code Level.Sections} and the
     * entities, the tile entities and the tile ticks in {@code Level} aren't written.
     */
    public static void writeColumn(File dimensionFolder, int chunkX, int chunkZ, NBTTagCompound columnTag)
        throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeColumn(chunkX, chunkZ, columnTag);
    }

    /** @param sectionY the section's y, which is 0 to 15 in a world of vanilla's height */
    public static boolean isSectionSaved(File dimensionFolder, int sectionX, int sectionY, int sectionZ)
        throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .hasSection(sectionX, sectionY, sectionZ);
    }

    /**
     * Returns the NBT of a saved section in the layout of {@link #writeSection}. A section of air in full skylight
     * doesn't have the tag {@code Palettized}.
     *
     * @return {@code null} when the section isn't saved
     */
    @Nullable
    public static NBTTagCompound readSection(File dimensionFolder, int sectionX, int sectionY, int sectionZ)
        throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readSection(sectionX, sectionY, sectionZ);
    }

    /**
     * Saves one section, and replaces what was saved of the section.
     *
     * @param sectionTag a tag as in {@code Level.Sections} with the blocks in the tag {@code Palettized}, which can
     *                   also have the {@code Entities}, the {@code TileEntities} and the {@code TileTicks} of the
     *                   section. Other tags are saved as they are
     */
    public static void writeSection(File dimensionFolder, int sectionX, int sectionY, int sectionZ,
        NBTTagCompound sectionTag) throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeSection(sectionX, sectionY, sectionZ, sectionTag);
    }

    /** Returns the position of each saved section of the dimension. */
    public static List<ChunkPosition> listSections(File dimensionFolder) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .listSections();
    }
}
