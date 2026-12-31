package com.armisael.palettized.world;

import static com.armisael.palettized.api.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.DeflaterOutputStream;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraftforge.common.util.Constants;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.armisael.palettized.api.IChunkConverter;
import com.armisael.palettized.api.PalettizedSections;
import com.armisael.palettized.biome.ColumnBiomes;
import com.armisael.palettized.section.EndlessIdsFormat;
import com.armisael.palettized.section.TerrainFormat;
import com.armisael.palettized.section.TestSections;
import com.armisael.palettized.worldformat.PalettizedFile;
import com.armisael.palettized.worldformat.RecordKey;
import com.armisael.palettized.worldformat.StoredRecord;

/** Checks that {@link WorldConversion} converts the chunks of each dimension's region folder, and only those. */
class WorldConversionTest {

    private static final long SEED = 3;
    private static final int SECTOR_BYTES = 4096;
    private static final int[] REGION = { 0, 0 };
    private static final Set<String> MANAGERS = Collections.emptySet();
    private static final int SECTOR_COUNT_BITS = 8;
    private static final String ENDLESS_IDS_BIOMES = "Biomes16v2";
    // three corners of a region of 32 by 32 chunks, and one chunk inside the region
    private static final int[][] CHUNK_POSITIONS = { { 0, 0 }, { 31, 31 }, { 0, 31 }, { 17, 5 } };

    /**
     * A pass converts every chunk of every region folder, and deletes the {@code .mca} files.
     * A second pass finds no region files. The pass doesn't change a region file outside a folder named region. A file
     * that can't be compacted converts too. A folder with the name of the compacted copy makes the compaction fail.
     */
    @Test
    void passConvertsEveryRegionFolder(@TempDir Path saveDirectory) throws IOException {
        String[] dimensions = { "", "DIM-1", "DIM-112" };
        int[][] regions = { { 0, 0 }, { -1, 2 }, { 3, -4 } };
        Path otherFile = saveDirectory.resolve("backups/r.0.0.mca");
        writeChunks(otherFile, dimensions.length);
        byte[] otherBytes = Files.readAllBytes(otherFile);
        List<List<NBTTagCompound>> originals = new ArrayList<>();
        for (int i = 0; i < dimensions.length; i++) {
            originals.add(writeChunks(resolveRegionFile(saveDirectory.resolve(dimensions[i]), regions[i]), i));
        }
        Files.createDirectories(saveDirectory.resolve("region/r.0.0.palettized.tmp/blocked"));

        WorldConversion.PassResult conversion = WorldConversion
            .convert(saveDirectory, MANAGERS, Collections.emptyList());
        WorldConversion.PassResult repeat = WorldConversion.convert(saveDirectory, MANAGERS, Collections.emptyList());

        assertEquals(0, conversion.failedFiles());
        assertEquals(dimensions.length, conversion.regionFiles());
        assertEquals(dimensions.length * CHUNK_POSITIONS.length, conversion.convertedChunks());
        assertEquals(0, repeat.regionFiles());
        for (int i = 0; i < dimensions.length; i++) {
            Path dimension = saveDirectory.resolve(dimensions[i]);
            assertFalse(Files.exists(resolveRegionFile(dimension, regions[i])));
            for (int chunk = 0; chunk < CHUNK_POSITIONS.length; chunk++) {
                NBTTagCompound original = originals.get(i)
                    .get(chunk);
                NBTTagCompound read = readChunk(dimension, regions[i], CHUNK_POSITIONS[chunk]);
                assertSameBlocks(original, read);
                assertSameBiomes(original, read);
            }
        }
        assertArrayEquals(otherBytes, Files.readAllBytes(otherFile));
    }

    /**
     * When a file can't be converted, the {@code .mca} files of every dimension stay, and the new files are deleted.
     * The next pass starts over from the {@code .mca} files that are left, and deletes new files that a crash left. A
     * folder with the name of the zone file makes the conversion fail.
     */
    @Test
    void failedFileKeepsTheRegionFiles(@TempDir Path saveDirectory) throws IOException {
        Path failing = saveDirectory.resolve("DIM-1");
        Path blockingFolder = failing.resolve("region/z.1.0.0.palettized");
        Path leftover = failing.resolve("region/r.0.0.palettized");
        Path[] regionFiles = { resolveRegionFile(saveDirectory, REGION), resolveRegionFile(failing, REGION),
            resolveRegionFile(failing, new int[] { 1, 0 }) };
        for (int i = 0; i < regionFiles.length; i++) {
            writeChunks(regionFiles[i], i);
        }
        Files.createDirectories(blockingFolder);

        WorldConversion.PassResult failed = WorldConversion.convert(saveDirectory, MANAGERS, Collections.emptyList());

        assertEquals(1, failed.failedFiles());
        for (Path regionFile : regionFiles) {
            assertTrue(Files.exists(regionFile));
        }
        assertFalse(Files.exists(leftover));

        Files.createFile(leftover);
        List<NBTTagCompound> changed = writeChunks(regionFiles[0], regionFiles.length);
        Files.delete(regionFiles[1]);
        Files.delete(blockingFolder);
        WorldConversion.PassResult conversion = WorldConversion
            .convert(saveDirectory, MANAGERS, Collections.emptyList());

        assertEquals(0, conversion.failedFiles());
        for (Path regionFile : regionFiles) {
            assertFalse(Files.exists(regionFile));
        }
        assertFalse(Files.exists(leftover));
        for (int chunk = 0; chunk < CHUNK_POSITIONS.length; chunk++) {
            assertSameBlocks(changed.get(chunk), readChunk(saveDirectory, REGION, CHUNK_POSITIONS[chunk]));
        }
    }

    /**
     * Region files beside Palettized files are terrain that the game generated again without Palettized. The chunks
     * of the Palettized files stay, and only a chunk that they don't have is added.
     */
    @Test
    void chunkInAPalettizedFileIsKept(@TempDir Path saveDirectory) throws IOException {
        final int MISSING = 1;
        Path regionFile = resolveRegionFile(saveDirectory, REGION);
        List<NBTTagCompound> originals = writeChunks(regionFile, 0);
        damageChunk(regionFile, CHUNK_POSITIONS[MISSING], false);
        WorldConversion.convert(saveDirectory, MANAGERS, Collections.emptyList());
        List<NBTTagCompound> generated = writeChunks(regionFile, 1);

        WorldConversion.PassResult conversion = WorldConversion
            .convert(saveDirectory, MANAGERS, Collections.emptyList());

        assertEquals(0, conversion.failedFiles());
        assertEquals(1, conversion.convertedChunks());
        for (int chunk = 0; chunk < CHUNK_POSITIONS.length; chunk++) {
            assertSameBlocks(
                (chunk == MISSING ? generated : originals).get(chunk),
                readChunk(saveDirectory, REGION, CHUNK_POSITIONS[chunk]));
        }
    }

    /**
     * A chunk that the game can't read is left out, and the other chunks of its region file convert. The region file
     * stays. Damage in the middle fails after the start of the stream decompresses.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void damagedChunkIsLeftOut(boolean inMiddle, @TempDir Path saveDirectory) throws IOException {
        Path regionFile = resolveRegionFile(saveDirectory, REGION);
        List<NBTTagCompound> originals = writeChunks(regionFile, 0);
        damageChunk(regionFile, CHUNK_POSITIONS[0], inMiddle);

        checkFirstChunkIsLeftOut(saveDirectory, originals);
    }

    /** A location without sectors counts as an unreadable chunk, and the other chunks of its region file convert. */
    @Test
    void locationWithoutSectorsIsLeftOut(@TempDir Path saveDirectory) throws IOException {
        final int SECTOR_COUNT_MASK = 0xFF;
        Path regionFile = resolveRegionFile(saveDirectory, REGION);
        List<NBTTagCompound> originals = writeChunks(regionFile, 0);
        try (RandomAccessFile file = new RandomAccessFile(regionFile.toFile(), "rw")) {
            file.seek(findLocationOffset(CHUNK_POSITIONS[0]));
            int location = file.readInt();
            file.seek(findLocationOffset(CHUNK_POSITIONS[0]));
            file.writeInt(location & ~SECTOR_COUNT_MASK);
        }

        checkFirstChunkIsLeftOut(saveDirectory, originals);
    }

    private static void checkFirstChunkIsLeftOut(Path saveDirectory, List<NBTTagCompound> originals)
        throws IOException {
        WorldConversion.PassResult conversion = WorldConversion
            .convert(saveDirectory, MANAGERS, Collections.emptyList());

        assertEquals(0, conversion.failedFiles());
        assertEquals(1, conversion.unreadableChunks());
        assertEquals(CHUNK_POSITIONS.length - 1, conversion.convertedChunks());
        assertTrue(Files.exists(resolveRegionFile(saveDirectory, REGION)));
        for (int chunk = 0; chunk < CHUNK_POSITIONS.length; chunk++) {
            NBTTagCompound read = readChunk(saveDirectory, REGION, CHUNK_POSITIONS[chunk]);
            if (chunk == 0) {
                assertNull(read);
            } else {
                assertSameBlocks(originals.get(chunk), read);
            }
        }
    }

    /** Hodgepodge saves a chunk of more than 255 sectors with the count 255 in its location. Such a chunk converts. */
    @Test
    void oversizedChunkConverts(@TempDir Path saveDirectory) throws IOException {
        // the oversized chunk replaces the chunk that `writeChunks()` saved there
        final int[] OVERSIZED = { 31, 31 };
        Path regionFile = resolveRegionFile(saveDirectory, REGION);
        writeChunks(regionFile, 0);
        byte[] filler = appendOversizedChunk(regionFile, OVERSIZED);

        WorldConversion.PassResult conversion = WorldConversion
            .convert(saveDirectory, MANAGERS, Collections.emptyList());

        assertEquals(0, conversion.failedFiles());
        assertEquals(CHUNK_POSITIONS.length, conversion.convertedChunks());
        assertArrayEquals(
            filler,
            readChunk(saveDirectory, REGION, OVERSIZED).getCompoundTag("Level")
                .getByteArray("Filler"));
    }

    /** A converter can read the blocks of a section, add tags to a section, and add a section. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void converterChangesTheSavedChunk(boolean isPalettized, @TempDir Path saveDirectory) throws IOException {
        final int[] NEGATIVE_REGION = { -1, 2 };
        final int ADDED_Y = 9;
        final int CHUNKS_PER_SIDE = 32;
        List<NBTTagCompound> originals = writeChunks(resolveRegionFile(saveDirectory, NEGATIVE_REGION), 0);
        IChunkConverter converter = createConverter((chunkX, chunkZ, chunkTag) -> {
            NBTTagList sections = readSections(chunkTag);
            for (int i = 0; i < sections.tagCount(); i++) {
                NBTTagCompound section = sections.getCompoundTagAt(i);
                section.setIntArray("ReadBlocks", PalettizedSections.readBlockIds(section));
            }
            NBTTagCompound added = new NBTTagCompound();
            added.setByte("Y", (byte) ADDED_Y);
            added.setIntArray("Position", new int[] { chunkX, chunkZ });
            sections.appendTag(added);
        });

        List<IChunkConverter> converters = Collections.singletonList(converter);
        if (isPalettized) {
            WorldConversion.convert(saveDirectory, MANAGERS, Collections.emptyList());
        }
        WorldConversion.PassResult conversion = isPalettized
            ? WorldConversion.convertSavedChunks(saveDirectory, converters)
            : WorldConversion.convert(saveDirectory, MANAGERS, converters);

        assertEquals(0, conversion.failedFiles());
        assertEquals(CHUNK_POSITIONS.length, conversion.convertedChunks());
        for (int chunk = 0; chunk < CHUNK_POSITIONS.length; chunk++) {
            int[] position = CHUNK_POSITIONS[chunk];
            NBTTagList expected = readSections(originals.get(chunk));
            NBTTagList sections = readSections(readChunk(saveDirectory, NEGATIVE_REGION, position));
            assertEquals(expected.tagCount() + 1, sections.tagCount());
            for (int i = 0; i < expected.tagCount(); i++) {
                assertArrayEquals(
                    TestSections.readEndlessIdsValues(EndlessIdsFormat.BLOCK_IDS, expected.getCompoundTagAt(i)),
                    sections.getCompoundTagAt(i)
                        .getIntArray("ReadBlocks"));
            }
            NBTTagCompound added = sections.getCompoundTagAt(expected.tagCount());
            assertEquals(ADDED_Y, added.getByte("Y"));
            assertArrayEquals(
                new int[] { NEGATIVE_REGION[0] * CHUNKS_PER_SIDE + position[0],
                    NEGATIVE_REGION[1] * CHUNKS_PER_SIDE + position[1] },
                added.getIntArray("Position"));
            assertArrayEquals(TerrainFormat.getEmpty(), added.getByteArray(TerrainFormat.TAG));
        }
    }

    static Stream<IChunkConverter> failingConverters() {
        final int OUTSIDE_THE_WORLD = 16;
        return Stream.of(
            createConverter((chunkX, chunkZ, chunkTag) -> { throw new IOException("checked"); }),
            createConverter((chunkX, chunkZ, chunkTag) -> { throw new IllegalStateException("unchecked"); }),
            createConverter((chunkX, chunkZ, chunkTag) -> {
                NBTTagCompound section = new NBTTagCompound();
                section.setByte("Y", (byte) OUTSIDE_THE_WORLD);
                readSections(chunkTag).appendTag(section);
            }));
    }

    private static IChunkConverter createConverter(ChunkChange change) {
        return new IChunkConverter() {

            @Override
            public String getName() {
                return "test";
            }

            @Override
            public void convertChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
                change.apply(chunkX, chunkZ, chunkTag);
            }
        };
    }

    /** When a converter fails or adds an invalid section, the file counts as failed and stays. */
    @ParameterizedTest
    @MethodSource("failingConverters")
    void failedConverterKeepsTheRegionFile(IChunkConverter converter, @TempDir Path saveDirectory) throws IOException {
        Path regionFile = resolveRegionFile(saveDirectory, REGION);
        writeChunks(regionFile, 0);

        WorldConversion.PassResult conversion = WorldConversion
            .convert(saveDirectory, MANAGERS, Collections.singletonList(converter));

        assertEquals(1, conversion.failedFiles());
        assertTrue(Files.exists(regionFile));
    }

    private static Path resolveRegionFile(Path dimension, int[] region) {
        return dimension.resolve("region/r." + region[0] + "." + region[1] + ".mca");
    }

    @Nullable
    private static NBTTagCompound readChunk(Path dimension, int[] region, int[] position) throws IOException {
        Path folder = dimension.resolve("region");
        Map<RecordKey, byte[]> payloads = new HashMap<>();
        for (String name : new String[] { "r." + region[0] + "." + region[1], "z." + region[0] + ".0." + region[1] }) {
            try (PalettizedFile file = PalettizedFile
                .open(folder.resolve(name + ".palettized"), name.startsWith("z."), MANAGERS)) {
                for (StoredRecord record : file.read(position[0], position[1])) {
                    payloads.put(record.key(), record.decompress());
                }
            }
        }
        return payloads.isEmpty() ? null : ChunkRecords.merge(position[0], position[1], payloads);
    }

    private static void assertSameBlocks(NBTTagCompound original, NBTTagCompound read) throws IOException {
        NBTTagList expected = readSections(original);
        NBTTagList sections = readSections(read);
        assertEquals(expected.tagCount(), sections.tagCount());
        for (int i = 0; i < expected.tagCount(); i++) {
            NBTTagCompound section = expected.getCompoundTagAt(i);
            assertArrayEquals(
                TestSections.readEndlessIdsValues(EndlessIdsFormat.BLOCK_IDS, section),
                PalettizedSections.readBlockIds(sections.getCompoundTagAt(i)));
            assertArrayEquals(
                TestSections.readEndlessIdsValues(EndlessIdsFormat.METADATA, section),
                PalettizedSections.readMetadata(sections.getCompoundTagAt(i)));
        }
    }

    private static void assertSameBiomes(NBTTagCompound original, NBTTagCompound read) {
        NBTTagCompound level = read.getCompoundTag("Level");
        assertFalse(level.hasKey(ENDLESS_IDS_BIOMES));
        assertArrayEquals(
            readValues(ColumnBiomes.readNbt(original.getCompoundTag("Level")), ColumnBiomes.SIZE),
            readValues(ColumnBiomes.readNbt(level), ColumnBiomes.SIZE));
    }

    private static NBTTagList readSections(NBTTagCompound chunkTag) {
        return chunkTag.getCompoundTag("Level")
            .getTagList("Sections", Constants.NBT.TAG_COMPOUND);
    }

    private static List<NBTTagCompound> writeChunks(Path regionFile, int seed) throws IOException {
        final int SECTIONS = 2;
        final int DISTINCT_VALUES = 17;
        Files.createDirectories(regionFile.getParent());
        RegionFile region = new RegionFile(regionFile.toFile());
        List<NBTTagCompound> chunkTags = new ArrayList<>();
        try {
            for (int[] position : CHUNK_POSITIONS) {
                NBTTagList sections = new NBTTagList();
                for (int y = 0; y < SECTIONS; y++) {
                    long sectionSeed = SEED + seed * 100L + position[0] * 10L + y;
                    sections.appendTag(
                        TestSections.createEndlessIdsSection(
                            y,
                            TestSections.generateValues(sectionSeed, DISTINCT_VALUES, TestSections.MAX_BLOCK_ID),
                            TestSections.generateValues(sectionSeed, DISTINCT_VALUES, TestSections.MAX_METADATA)));
                }
                NBTTagCompound level = new NBTTagCompound();
                level.setInteger("xPos", position[0]);
                level.setInteger("zPos", position[1]);
                level.setTag("Sections", sections);
                byte[] biomes = new byte[2 * ColumnBiomes.SIZE];
                biomes[2 * position[0]] = (byte) (seed + 1);
                level.setByteArray(ENDLESS_IDS_BIOMES, biomes);
                NBTTagCompound chunkTag = new NBTTagCompound();
                chunkTag.setTag("Level", level);
                try (DataOutputStream out = region.getChunkDataOutputStream(position[0], position[1])) {
                    CompressedStreamTools.write(chunkTag, out);
                }
                chunkTags.add(chunkTag);
            }
        } finally {
            region.close();
        }
        return chunkTags;
    }

    // overwrites bytes of the compressed NBT at the start or in the middle, so zlib rejects the stream
    private static void damageChunk(Path regionFile, int[] position, boolean inMiddle) throws IOException {
        final int DATA_START = Integer.BYTES + 1;
        final int DAMAGED_BYTES = 16;
        ByteBuffer file = ByteBuffer.wrap(Files.readAllBytes(regionFile));
        int start = findRecordStart(file, position);
        int offset = inMiddle ? DATA_START + file.getInt(start) / 2 : DATA_START;
        try (RandomAccessFile out = new RandomAccessFile(regionFile.toFile(), "rw")) {
            out.seek(start + offset);
            byte[] garbage = new byte[DAMAGED_BYTES];
            Arrays.fill(garbage, (byte) 0xFF);
            out.write(garbage);
        }
    }

    private static int findRecordStart(ByteBuffer file, int[] position) {
        int location = file.getInt(findLocationOffset(position));
        return (location >>> SECTOR_COUNT_BITS) * SECTOR_BYTES;
    }

    private static int findLocationOffset(int[] position) {
        final int CHUNKS_PER_SIDE = 32;
        return (position[0] + position[1] * CHUNKS_PER_SIDE) * Integer.BYTES;
    }

    /**
     * Appends a chunk without sections whose record takes more than 255 sectors and fills its last sector, and points
     * the chunk's location at the record with the count 255. Returns the filler bytes. The filler bytes are random, so
     * zlib can't shrink them.
     */
    private static byte[] appendOversizedChunk(Path regionFile, int[] position) throws IOException {
        final int FILLER_BYTES = 256 * SECTOR_BYTES;
        final int OVERSIZED_COUNT = 255;
        final byte ZLIB = 2;
        final int RECORD_HEADER_BYTES = Integer.BYTES + 1;
        byte[] filler = new byte[FILLER_BYTES];
        new Random(SEED).nextBytes(filler);
        NBTTagCompound level = new NBTTagCompound();
        level.setInteger("xPos", position[0]);
        level.setInteger("zPos", position[1]);
        level.setByteArray("Filler", filler);
        level.setTag("Sections", new NBTTagList());
        NBTTagCompound chunkTag = new NBTTagCompound();
        chunkTag.setTag("Level", level);
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(compressed))) {
            CompressedStreamTools.write(chunkTag, out);
        }
        // zlib ignores bytes after the end of the stream, so zeros pad the record to a whole number of sectors
        int recordBytes = RECORD_HEADER_BYTES + compressed.size();
        int paddedBytes = (recordBytes + SECTOR_BYTES - 1) / SECTOR_BYTES * SECTOR_BYTES;
        byte[] data = Arrays.copyOf(compressed.toByteArray(), paddedBytes - RECORD_HEADER_BYTES);
        byte[] record = ByteBuffer.allocate(Integer.BYTES + 1 + data.length)
            .putInt(data.length + 1)
            .put(ZLIB)
            .put(data)
            .array();

        // vanilla's RegionFile allocates (length + 5) / 4096 + 1 sectors for a chunk of length bytes
        long startSector = (Files.size(regionFile) + SECTOR_BYTES - 1) / SECTOR_BYTES;
        long sectors = (data.length + 5) / SECTOR_BYTES + 1;
        try (RandomAccessFile file = new RandomAccessFile(regionFile.toFile(), "rw")) {
            file.setLength((startSector + sectors) * SECTOR_BYTES);
            file.seek(startSector * SECTOR_BYTES);
            file.write(record);
            file.seek(findLocationOffset(position));
            file.writeInt((int) startSector << SECTOR_COUNT_BITS | OVERSIZED_COUNT);
        }
        return filler;
    }

    private interface ChunkChange {

        void apply(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException;
    }
}
