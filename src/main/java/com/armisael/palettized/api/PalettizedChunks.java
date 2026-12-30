package com.armisael.palettized.api;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.common.util.Constants;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.biome.ColumnBiomes;
import com.armisael.palettized.world.ChunkStorage;

/**
 * {@code PalettizedChunks} reads the saved chunks of a running server for mods that read region files without
 * Palettized, and reads and writes a chunk by column and section for mods that save that way. Any thread may call
 * these methods. {@link #registerConverter} is for mods that add their own data to the chunks of an existing world.
 *
 * <p>
 * A dimension folder is {@code WorldServer.getChunkSaveLocation()}: the world's folder for the Overworld, or the
 * dimension's folder in the world's folder.
 */
public final class PalettizedChunks {

    private static final List<IChunkConverter> CONVERTERS = new CopyOnWriteArrayList<>();

    private PalettizedChunks() {}

    public static void registerConverter(IChunkConverter converter) {
        CONVERTERS.add(converter);
    }

    public static List<IChunkConverter> getConverters() {
        return Collections.unmodifiableList(CONVERTERS);
    }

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

    /**
     * Returns the 256 biome IDs of a saved chunk. The biome at block x, z in the chunk is at {@code [z << 4 | x]}. A
     * biome that isn't set yet has the ID 65535.
     *
     * @param levelTag the tag {@code Level} of {@link #readChunk} or {@link #readColumn}
     * @return {@code null} when the tag has no Palettized biomes
     * @throws IOException if the biomes are damaged
     */
    @Nullable
    public static int[] readBiomes(NBTTagCompound levelTag) throws IOException {
        if (!levelTag.hasKey(ColumnBiomes.TAG, Constants.NBT.TAG_INT_ARRAY)) {
            return null;
        }
        int[] biomeIds = new int[ColumnBiomes.SIZE];
        try {
            ColumnBiomes.readNbt(levelTag)
                .copyValues(biomeIds);
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.debug("api.biomes.damaged reason={}", exception.getMessage());
            throw new IOException(exception.getMessage(), exception);
        }
        return biomeIds;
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

    /**
     * Returns the NBT of each saved chunk as {@link #readColumn} does, by the chunk's position. A chunk that isn't
     * saved has no entry. The chunks that are in one file are read together. A file has 32 chunks on each side.
     */
    public static Map<ChunkCoordIntPair, NBTTagCompound> readColumns(File dimensionFolder,
        Collection<ChunkCoordIntPair> columns) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readColumns(columns);
    }

    /**
     * Saves each chunk as {@link #writeColumn} does. The chunks that are in one file are one write to the file.
     *
     * @param columnTags the tag of each chunk by the chunk's position
     */
    public static void writeColumns(File dimensionFolder, Map<ChunkCoordIntPair, NBTTagCompound> columnTags)
        throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeColumns(columnTags);
    }

    /** @param sectionY the section's y, which is 0 to 15 in a world of vanilla's height */
    public static boolean isSectionSaved(File dimensionFolder, int sectionX, int sectionY, int sectionZ)
        throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .hasSection(sectionX, sectionY, sectionZ);
    }

    /**
     * Returns the NBT of a saved section in the layout of {@link #writeSection}. A section of air in full skylight
     * doesn't have the tag {@code Palettized}. The NBT doesn't have the tag {@code Y}.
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
     * Returns the NBT of each saved section as {@link #readSection} does, by the section's position. A section that
     * isn't saved has no entry. The sections that are in one file are read together.
     */
    public static Map<ChunkPosition, NBTTagCompound> readSections(File dimensionFolder,
        Collection<ChunkPosition> sections) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readSections(sections);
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

    /**
     * Saves each section as {@link #writeSection} does. The sections that are in one file are one write to the file. A
     * file has 32 sections on each side.
     *
     * @param sectionTags the tag of each section by its position, as in {@link #listSections}
     */
    public static void writeSections(File dimensionFolder, Map<ChunkPosition, NBTTagCompound> sectionTags)
        throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeSections(sectionTags);
    }

    /** Returns the position of each saved section of the dimension. */
    public static List<ChunkPosition> listSections(File dimensionFolder) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .listSections();
    }

    /**
     * Copies the given chunks of a region file or a zone file to a new file. Suspend world saves until the region file
     * and its zone files are copied, or the copies can be from different saves.
     *
     * @param source a file in the {@code region} folder of a dimension
     * @param target a file that doesn't exist or is empty
     * @return the number of chunks that the copy has
     * @throws IOException              if a file can't be read or written, or a given chunk is damaged
     * @throws IllegalArgumentException if {@code source} doesn't have the name of a region file or a zone file
     */
    public static int copyChunks(File source, Collection<ChunkCoordIntPair> chunks, File target) throws IOException {
        File regionFolder = source.getAbsoluteFile()
            .getParentFile();
        return ChunkStorage.of(regionFolder.getParentFile())
            .copyChunks(source.getName(), chunks, target);
    }

    /**
     * Forces the columns and the sections that were written before this call to disk, and waits until that is done.
     * Palettized also does this without a wait when a save of the world ends, so only a mod that needs the wait calls
     * this method.
     */
    public static void flush(File dimensionFolder) throws IOException {
        ChunkStorage.of(dimensionFolder)
            .flush();
    }
}
