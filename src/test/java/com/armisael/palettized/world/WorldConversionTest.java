package com.armisael.palettized.world;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.DeflaterOutputStream;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraftforge.common.util.Constants;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.armisael.palettized.section.TerrainFormat;
import com.armisael.palettized.section.TestSections;

/** Checks that {@link WorldConversion} rewrites the chunks of each dimension's region folder, and only those. */
class WorldConversionTest {

    private static final long SEED = 3;
    private static final int SECTOR_BYTES = 4096;
    private static final int CHUNKS = 1024;
    private static final int SECTOR_COUNT_BITS = 8;
    // three corners of a region of 32 by 32 chunks, and one chunk inside the region
    private static final int[][] CHUNK_POSITIONS = { { 0, 0 }, { 31, 31 }, { 0, 31 }, { 17, 5 } };

    /**
     * A pass converts every section of every region folder, and a second pass rewrites nothing. A converted region file
     * has no unused sectors and keeps the timestamp of each chunk. The pass doesn't change a region file outside a
     * folder named region.
     */
    @Test
    void passConvertsEveryRegionFolder(@TempDir Path saveDirectory) throws IOException {
        List<Path> regionFiles = Arrays.asList(
            saveDirectory.resolve("region/r.0.0.mca"),
            saveDirectory.resolve("DIM-1/region/r.-1.2.mca"),
            saveDirectory.resolve("DIM-112/region/r.3.-4.mca"));
        Path otherFile = saveDirectory.resolve("backups/r.0.0.mca");
        List<NBTTagCompound> originals = new ArrayList<>();
        int seed = 0;
        for (Path regionFile : regionFiles) {
            originals.addAll(writeChunks(regionFile, seed++));
        }
        List<NBTTagCompound> otherOriginals = writeChunks(otherFile, seed);
        List<int[]> timestamps = new ArrayList<>();
        for (Path regionFile : regionFiles) {
            timestamps.add(readTimestamps(regionFile));
        }

        WorldConversion.PassResult conversion = WorldConversion.convert(saveDirectory);
        WorldConversion.PassResult repeat = WorldConversion.convert(saveDirectory);

        assertEquals(0, conversion.failedFiles());
        assertEquals(regionFiles.size(), conversion.regionFiles());
        assertEquals(originals.size(), conversion.rewrittenChunks());
        assertEquals(0, repeat.rewrittenChunks());
        List<NBTTagCompound> expected = new ArrayList<>();
        for (NBTTagCompound chunkTag : originals) {
            expected.add(convertSections(chunkTag));
        }
        assertEquals(expected, readAllChunks(regionFiles));
        assertEquals(otherOriginals, readAllChunks(Arrays.asList(otherFile)));
        for (int i = 0; i < regionFiles.size(); i++) {
            assertEquals(0, countUnusedSectors(regionFiles.get(i)));
            assertArrayEquals(timestamps.get(i), readTimestamps(regionFiles.get(i)));
        }
    }

    /** Returns each chunk position once with damage at the start of the compressed NBT and once in the middle. */
    static Stream<Arguments> damageCases() {
        return IntStream.range(0, CHUNK_POSITIONS.length)
            .boxed()
            .flatMap(index -> Stream.of(Arguments.of(index, false), Arguments.of(index, true)));
    }

    /**
     * A chunk that the game can't read keeps its bytes, and the other chunks of its region file convert. Each chunk
     * position takes a turn as the damaged chunk. Damage mid-stream fails after the start of the stream decompresses.
     */
    @ParameterizedTest
    @MethodSource("damageCases")
    void damagedChunkKeepsItsBytes(int damagedIndex, boolean inMiddle, @TempDir Path saveDirectory) throws IOException {
        final int[] DAMAGED = CHUNK_POSITIONS[damagedIndex];
        Path regionFile = saveDirectory.resolve("region/r.0.0.mca");
        writeChunks(regionFile, 0);
        damageChunk(regionFile, DAMAGED, inMiddle);
        byte[] damagedRecord = readRecord(regionFile, DAMAGED);

        WorldConversion.PassResult conversion = WorldConversion.convert(saveDirectory);

        assertEquals(0, conversion.failedFiles());
        assertEquals(1, conversion.unreadableChunks());
        assertEquals(CHUNK_POSITIONS.length - 1, conversion.rewrittenChunks());
        assertArrayEquals(damagedRecord, readRecord(regionFile, DAMAGED));
    }

    /**
     * Hodgepodge saves a chunk of more than 255 sectors with the count 255 in its location. Such a chunk keeps its
     * whole record, also as a last record that fills its last sector, and the other chunks convert.
     */
    @Test
    void oversizedChunkKeepsItsWholeRecord(@TempDir Path saveDirectory) throws IOException {
        // the last chunk of the region, so the chunk's record is the last record of the copy. The oversized chunk
        // replaces the chunk that `writeChunks()` saved there, and three chunks are left to convert
        final int[] OVERSIZED = { 31, 31 };
        Path regionFile = saveDirectory.resolve("region/r.0.0.mca");
        writeChunks(regionFile, 0);
        byte[] oversizedRecord = appendOversizedChunk(regionFile, OVERSIZED);

        WorldConversion.PassResult conversion = WorldConversion.convert(saveDirectory);

        assertEquals(0, conversion.failedFiles());
        assertEquals(0, conversion.unreadableChunks());
        assertEquals(CHUNK_POSITIONS.length - 1, conversion.rewrittenChunks());
        assertArrayEquals(oversizedRecord, readRecord(regionFile, OVERSIZED));
        // Hodgepodge's `RegionFile` reads (length + 4) / 4096 + 1 sectors for a location with the count 255
        long start = findRecordStart(ByteBuffer.wrap(Files.readAllBytes(regionFile)), OVERSIZED);
        assertTrue(start + (oversizedRecord.length / SECTOR_BYTES + 1L) * SECTOR_BYTES <= Files.size(regionFile));
    }

    /** A location without sectors counts as an unreadable chunk, and the other chunks of its region file convert. */
    @Test
    void locationWithoutSectorsCountsAsUnreadable(@TempDir Path saveDirectory) throws IOException {
        final int SECTOR_COUNT_MASK = 0xFF;
        Path regionFile = saveDirectory.resolve("region/r.0.0.mca");
        writeChunks(regionFile, 0);
        try (RandomAccessFile file = new RandomAccessFile(regionFile.toFile(), "rw")) {
            file.seek(findLocationOffset(CHUNK_POSITIONS[0]));
            int location = file.readInt();
            file.seek(findLocationOffset(CHUNK_POSITIONS[0]));
            file.writeInt(location & ~SECTOR_COUNT_MASK);
        }

        WorldConversion.PassResult conversion = WorldConversion.convert(saveDirectory);

        assertEquals(0, conversion.failedFiles());
        assertEquals(1, conversion.unreadableChunks());
        assertEquals(CHUNK_POSITIONS.length - 1, conversion.rewrittenChunks());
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

    private static List<NBTTagCompound> readAllChunks(List<Path> regionFiles) throws IOException {
        List<NBTTagCompound> chunkTags = new ArrayList<>();
        for (Path regionFile : regionFiles) {
            RegionFile region = new RegionFile(regionFile.toFile());
            try {
                for (int[] position : CHUNK_POSITIONS) {
                    try (DataInputStream in = region.getChunkDataInputStream(position[0], position[1])) {
                        chunkTags.add(CompressedStreamTools.read(in));
                    }
                }
            } finally {
                region.close();
            }
        }
        return chunkTags;
    }

    private static int[] readTimestamps(Path regionFile) throws IOException {
        int[] timestamps = new int[CHUNKS];
        ByteBuffer.wrap(Files.readAllBytes(regionFile), SECTOR_BYTES, SECTOR_BYTES)
            .asIntBuffer()
            .get(timestamps);
        return timestamps;
    }

    private static int countUnusedSectors(Path regionFile) throws IOException {
        final int HEADER_SECTORS = 2;
        ByteBuffer header = ByteBuffer.wrap(Files.readAllBytes(regionFile));
        int usedSectors = HEADER_SECTORS;
        for (int chunk = 0; chunk < CHUNKS; chunk++) {
            usedSectors += header.getInt(chunk * Integer.BYTES) & 0xFF;
        }
        return (int) (Files.size(regionFile) / SECTOR_BYTES) - usedSectors;
    }

    /** Returns the bytes of the chunk's record, from the length to the end of the compressed NBT. */
    private static byte[] readRecord(Path regionFile, int[] position) throws IOException {
        ByteBuffer file = ByteBuffer.wrap(Files.readAllBytes(regionFile));
        int start = findRecordStart(file, position);
        byte[] record = new byte[Integer.BYTES + file.getInt(start)];
        ((ByteBuffer) file.position(start)).get(record);
        return record;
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
     * the chunk's location at the record with the count 255. Returns the record. The filler bytes are random, so zlib
     * can't shrink them.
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
        return record;
    }

    private static NBTTagCompound convertSections(NBTTagCompound chunkTag) {
        NBTTagCompound converted = (NBTTagCompound) chunkTag.copy();
        NBTTagList sections = converted.getCompoundTag("Level")
            .getTagList("Sections", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound sectionTag = sections.getCompoundTagAt(i);
            byte[] terrain = TerrainFormat.readSectionTag(sectionTag);
            TerrainFormat.removeTags(sectionTag);
            sectionTag.setByteArray(TerrainFormat.TAG, terrain);
        }
        return converted;
    }
}
