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
 * Reads and writes the saved chunks of a running server, whole or by column and section. Any thread may call these
 * methods. A dimension folder is {@code WorldServer.getChunkSaveLocation()}.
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

    public static boolean isChunkSaved(File dimensionFolder, int chunkX, int chunkZ) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .hasChunk(chunkX, chunkZ);
    }

    /**
     * Returns the NBT of a saved chunk in the layout of an {@code .mca} file. {@link PalettizedSections} reads the
     * blocks of each tag in {@code Level.Sections}. Damaged blocks, entities or manager data are logged and left out.
     *
     * @return {@code null} when the chunk isn't saved
     * @throws IOException if the file can't be read, or the column or the section tags are damaged
     */
    @Nullable
    public static NBTTagCompound readChunk(File dimensionFolder, int chunkX, int chunkZ) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readChunk(chunkX, chunkZ);
    }

    /**
     * Returns the biome IDs of a saved chunk, indexed by {@code z << 4 | x}. A biome that isn't set yet is 65535.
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

    public static List<ChunkCoordIntPair> listChunks(File dimensionFolder) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .listChunks();
    }

    /**
     * Returns the NBT of a saved chunk without its sections, entities, tile entities and tile ticks. Damaged manager
     * data is logged and left out.
     *
     * @return {@code null} when the chunk isn't saved
     * @throws IOException if the file can't be read, or the column is damaged
     */
    @Nullable
    public static NBTTagCompound readColumn(File dimensionFolder, int chunkX, int chunkZ) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readColumn(chunkX, chunkZ);
    }

    /**
     * Marks the chunk as saved. Sections, entities, tile entities and tile ticks in the tag are ignored.
     */
    public static void writeColumn(File dimensionFolder, int chunkX, int chunkZ, NBTTagCompound columnTag)
        throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeColumn(chunkX, chunkZ, columnTag);
    }

    /** Reads the chunks of each file together. A chunk that isn't saved has no entry. */
    public static Map<ChunkCoordIntPair, NBTTagCompound> readColumns(File dimensionFolder,
        Collection<ChunkCoordIntPair> columns) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readColumns(columns);
    }

    /** Writes the chunks of each file together. */
    public static void writeColumns(File dimensionFolder, Map<ChunkCoordIntPair, NBTTagCompound> columnTags)
        throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeColumns(columnTags);
    }

    /** @param sectionY 0 to 15 in a world of vanilla's height */
    public static boolean isSectionSaved(File dimensionFolder, int sectionX, int sectionY, int sectionZ)
        throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .hasSection(sectionX, sectionY, sectionZ);
    }

    /**
     * Returns the tag that {@link #writeSection} saved, without {@code Y}. The tag {@code Palettized} is missing when
     * the section is air in full skylight, or when its blocks are damaged.
     *
     * @return {@code null} when the section isn't saved
     * @throws IOException if the file can't be read, or the section tags are damaged
     */
    @Nullable
    public static NBTTagCompound readSection(File dimensionFolder, int sectionX, int sectionY, int sectionZ)
        throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readSection(sectionX, sectionY, sectionZ);
    }

    /** Reads the sections of each file together. A section that isn't saved has no entry. */
    public static Map<ChunkPosition, NBTTagCompound> readSections(File dimensionFolder,
        Collection<ChunkPosition> sections) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .readSections(sections);
    }

    /**
     * Saves a section, and replaces all that was saved of it.
     *
     * @param sectionTag a tag as in {@code Level.Sections}, with the blocks in the tag {@code Palettized}. It can also
     *                   have the {@code Entities}, {@code TileEntities} and {@code TileTicks} of the section
     */
    public static void writeSection(File dimensionFolder, int sectionX, int sectionY, int sectionZ,
        NBTTagCompound sectionTag) throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeSection(sectionX, sectionY, sectionZ, sectionTag);
    }

    /** Writes the sections of each file together. */
    public static void writeSections(File dimensionFolder, Map<ChunkPosition, NBTTagCompound> sectionTags)
        throws IOException {
        ChunkStorage.of(dimensionFolder)
            .writeSections(sectionTags);
    }

    /** Returns section positions, not block positions. */
    public static List<ChunkPosition> listSections(File dimensionFolder) throws IOException {
        return ChunkStorage.of(dimensionFolder)
            .listSections();
    }

    /**
     * Copies chunks of a region file or a zone file. Suspend world saves until the region file and its zone files are
     * copied, or the copies can be from different saves.
     *
     * @param target a file that doesn't exist or is empty
     * @return the number of chunks that the copy has
     * @throws IOException              if a file can't be read or written, or a given chunk is damaged
     * @throws IllegalArgumentException if {@code source} isn't named like a region file or a zone file
     */
    public static int copyChunks(File source, Collection<ChunkCoordIntPair> chunks, File target) throws IOException {
        File regionFolder = source.getAbsoluteFile()
            .getParentFile();
        return ChunkStorage.of(regionFolder.getParentFile())
            .copyChunks(source.getName(), chunks, target);
    }

    /**
     * Forces earlier writes to disk, and waits for that. Palettized does the same without the wait when a world save
     * ends.
     */
    public static void flush(File dimensionFolder) throws IOException {
        ChunkStorage.of(dimensionFolder)
            .flush();
    }
}
