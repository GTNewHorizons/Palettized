package com.armisael.palettized.worldformat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.armisael.palettized.config.WorldFormatConfig;
import com.armisael.palettized.worldformat.PalettizedFolder.FilePosition;
import com.google.common.primitives.Bytes;

/**
 * Checks that {@link PalettizedFolder} finds each chunk's files, and reads chunks back after it closed or compacted a
 * file.
 */
class PalettizedFolderTest {

    // both sides of the border between two files, and a position far from the spawn
    private static final int[][] CHUNKS = { { 0, 0 }, { -1, 0 }, { 31, -32 }, { 32, -33 }, { -1875000, 1874999 } };

    @TempDir
    Path folder;
    private Path folderPath;
    private PalettizedFolder palettizedFolder;

    @BeforeEach
    void createPalettizedFolder() {
        folderPath = folder.resolve("region");
        palettizedFolder = new PalettizedFolder(folderPath, Collections.emptySet());
    }

    /** A read of a chunk that isn't saved doesn't create a file. A close finishes the zone files first. */
    @Test
    void chunksReadBackAfterAClose() throws IOException {
        assertTrue(
            palettizedFolder.read(0, 0)
                .isEmpty());
        assertFalse(Files.exists(folderPath));
        for (int i = 0; i < CHUNKS.length; i++) {
            assertFalse(palettizedFolder.hasChunk(CHUNKS[i][0], CHUNKS[i][1]));
            save(CHUNKS[i], new byte[] { (byte) i });
            palettizedFolder.writeSections(
                Collections.singletonMap(
                    new ChunkPosition(CHUNKS[i][0], 0, CHUNKS[i][1]),
                    Collections.singletonMap(RecordKey.createTerrain(0), new byte[] { (byte) i })));
        }
        palettizedFolder.close();
        List<FileTime> zoneTimes = listModifiedTimes("z.");
        List<FileTime> regionTimes = listModifiedTimes("r.");
        assertTrue(
            Collections.max(zoneTimes)
                .compareTo(Collections.min(regionTimes)) <= 0);
        for (int i = 0; i < CHUNKS.length; i++) {
            assertTrue(palettizedFolder.hasChunk(CHUNKS[i][0], CHUNKS[i][1]));
            assertArrayEquals(new byte[] { (byte) i }, read(CHUNKS[i]));
        }
        Set<ChunkCoordIntPair> expected = Arrays.stream(CHUNKS)
            .map(chunk -> new ChunkCoordIntPair(chunk[0], chunk[1]))
            .collect(Collectors.toSet());
        assertEquals(expected, new HashSet<>(palettizedFolder.listChunks()));
        palettizedFolder.close();
    }

    /**
     * A save of many sections appends to each zone file once, and replaces only the sections it has. A section across
     * the border of the zone goes to the file of its zone.
     */
    @Test
    void sectionsOfAZoneAreOneBatch() throws IOException {
        final int SECTIONS_IN_ZONE = 3;
        ChunkPosition belowBorder = new ChunkPosition(5, 31, 70);
        ChunkPosition replaced = new ChunkPosition(5, 35, 70);
        ChunkPosition kept = new ChunkPosition(5, 36, 70);
        ChunkPosition otherColumn = new ChunkPosition(6, 35, 70);
        Map<RecordKey, byte[]> earlier = new HashMap<>();
        earlier.put(RecordKey.createTerrain(3), new byte[] { 1 });
        earlier.put(RecordKey.createContents(3), new byte[] { 2 });
        Map<ChunkPosition, Map<RecordKey, byte[]>> sections = new LinkedHashMap<>();
        sections.put(replaced, Collections.singletonMap(RecordKey.createTerrain(3), new byte[] { 3 }));
        sections.put(otherColumn, Collections.singletonMap(RecordKey.createTerrain(3), new byte[] { 4 }));
        sections
            .put(new ChunkPosition(5, 37, 70), Collections.singletonMap(RecordKey.createTerrain(5), new byte[] { 5 }));
        sections.put(belowBorder, Collections.singletonMap(RecordKey.createTerrain(31), new byte[] { 7 }));
        PalettizedFolder separate = new PalettizedFolder(folder.resolve("separate"), Collections.emptySet());
        for (PalettizedFolder each : Arrays.asList(palettizedFolder, separate)) {
            each.writeSections(Collections.singletonMap(replaced, earlier));
            each.writeSections(
                Collections.singletonMap(kept, Collections.singletonMap(RecordKey.createTerrain(4), new byte[] { 6 })));
        }

        palettizedFolder.writeSections(sections);
        for (Map.Entry<ChunkPosition, Map<RecordKey, byte[]>> section : sections.entrySet()) {
            separate.writeSections(Collections.singletonMap(section.getKey(), section.getValue()));
        }

        String zone = "z.0.1.2.palettized";
        assertEquals(
            (SECTIONS_IN_ZONE - 1) * PalettizedFileFormat.BATCH_HEADER_BYTES,
            Files.size(
                folder.resolve("separate")
                    .resolve(zone))
                - Files.size(folderPath.resolve(zone)));
        assertEquals(Collections.singletonList(RecordKey.createTerrain(3)), readSectionKeys(replaced.chunkPosY));
        assertEquals(Collections.singletonList(RecordKey.createTerrain(4)), readSectionKeys(kept.chunkPosY));
        assertEquals(Collections.singletonList(RecordKey.createTerrain(31)), readSectionKeys(belowBorder.chunkPosY));
        assertArrayEquals(
            new byte[] { 4 },
            palettizedFolder.readSections(Collections.singletonList(otherColumn))
                .get(otherColumn)
                .get(0)
                .decompress());
        palettizedFolder.close();
        separate.close();
    }

    /** A copy of a region file or a zone file has the selected chunks of that file. The source file doesn't change. */
    @Test
    void copyHasOnlyTheSelectedChunks() throws IOException {
        final int GENERATED_CHUNKS = 200;
        final int RANGE = 64;
        FilePosition region = FilePosition.ofRegion(-1, 0);
        ChunkCoordIntPair unsaved = new ChunkCoordIntPair(-5, 5);
        // two corners of the file, and a chunk of the next file
        Set<ChunkCoordIntPair> selected = new LinkedHashSet<>(
            Arrays.asList(new ChunkCoordIntPair(-1, 0), new ChunkCoordIntPair(-32, 31), new ChunkCoordIntPair(0, 0)));
        Set<ChunkCoordIntPair> saved = new LinkedHashSet<>(selected);
        Random random = new Random(1);
        for (int i = 0; i < GENERATED_CHUNKS; i++) {
            ChunkCoordIntPair chunk = new ChunkCoordIntPair(
                random.nextInt(RANGE) - RANGE / 2,
                random.nextInt(RANGE) - RANGE / 2);
            saved.add(chunk);
            if (random.nextBoolean()) {
                selected.add(chunk);
            }
        }
        saved.remove(unsaved);
        selected.add(unsaved);
        for (ChunkCoordIntPair chunk : saved) {
            Map<RecordKey, byte[]> payloads = new HashMap<>();
            for (RecordKey key : Arrays
                .asList(RecordKey.COLUMN, RecordKey.createTerrain(3), RecordKey.createSectionTags(3))) {
                byte[] payload = new byte[8];
                random.nextBytes(payload);
                payloads.put(key, payload);
            }
            palettizedFolder.write(chunk.chunkXPos, chunk.chunkZPos, payloads, key -> true);
        }
        Set<ChunkCoordIntPair> expected = selected.stream()
            .filter(chunk -> saved.contains(chunk) && region.isFileOf(chunk.chunkXPos, chunk.chunkZPos))
            .collect(Collectors.toSet());

        Path copyPath = Files.createDirectory(folder.resolve("copy"));
        for (FilePosition position : Arrays.asList(region, FilePosition.ofZone(-1, 0, 0))) {
            Path source = folderPath.resolve(position.toFileName());
            byte[] sourceBytes = Files.readAllBytes(source);
            // the target can be an empty file
            Path target = Files.createFile(copyPath.resolve(position.toFileName()));
            assertEquals(expected.size(), palettizedFolder.copyChunks(position, selected, target));
            assertArrayEquals(sourceBytes, Files.readAllBytes(source));
        }

        PalettizedFolder copy = new PalettizedFolder(copyPath, Collections.emptySet());
        assertEquals(expected, new HashSet<>(copy.listChunks()));
        assertEquals(
            expected,
            copy.listSections()
                .stream()
                .map(section -> new ChunkCoordIntPair(section.chunkPosX, section.chunkPosZ))
                .collect(Collectors.toSet()));
        for (ChunkCoordIntPair chunk : expected) {
            assertEquals(readPayloads(palettizedFolder, chunk), readPayloads(copy, chunk));
        }
        palettizedFolder.close();
        copy.close();
    }

    private static Map<RecordKey, List<Byte>> readPayloads(PalettizedFolder source, ChunkCoordIntPair chunk)
        throws IOException {
        Map<RecordKey, List<Byte>> payloads = new HashMap<>();
        for (StoredRecord record : source.read(chunk.chunkXPos, chunk.chunkZPos)) {
            payloads.put(record.key(), Bytes.asList(record.decompress()));
        }
        return payloads;
    }

    /** A read of many sections returns the records of each saved section under the position of the section. */
    @Test
    void sectionsReadTogetherHaveTheirOwnRecords() throws IOException {
        final int GENERATED_SECTIONS = 60;
        final int RANGE = 80;
        // two columns of one zone file, and both sides of the border between two zones and two files
        Set<ChunkPosition> positions = new LinkedHashSet<>(
            Arrays.asList(
                new ChunkPosition(5, 35, 70),
                new ChunkPosition(6, 35, 70),
                new ChunkPosition(5, 36, 70),
                new ChunkPosition(5, 31, 70),
                new ChunkPosition(31, 32, 70),
                new ChunkPosition(32, 32, 70)));
        Random random = new Random(1);
        for (int i = 0; i < GENERATED_SECTIONS; i++) {
            positions.add(
                new ChunkPosition(
                    random.nextInt(RANGE) - RANGE / 2,
                    random.nextInt(RANGE) - RANGE / 2,
                    random.nextInt(RANGE) - RANGE / 2));
        }
        List<ChunkPosition> saved = new ArrayList<>(positions);
        Map<ChunkPosition, Map<RecordKey, byte[]>> sections = new LinkedHashMap<>();
        for (int i = 0; i < saved.size(); i++) {
            RecordKey key = RecordKey.createTerrain(PalettizedFolder.getSectionInZone(saved.get(i).chunkPosY));
            sections.put(saved.get(i), Collections.singletonMap(key, new byte[] { (byte) i }));
        }
        palettizedFolder.writeSections(sections);
        List<ChunkPosition> requested = new ArrayList<>(saved);
        // a section without a record in a file that exists, and one in a file that doesn't exist
        requested.add(new ChunkPosition(5, 35, RANGE));
        requested.add(new ChunkPosition(5, 35, 2000));

        Map<ChunkPosition, List<StoredRecord>> read = palettizedFolder.readSections(requested);

        assertEquals(new HashSet<>(saved), read.keySet());
        assertEquals(new HashSet<>(saved), new HashSet<>(palettizedFolder.listSections()));
        for (ChunkPosition position : requested) {
            assertEquals(
                saved.contains(position),
                palettizedFolder.hasSection(position.chunkPosX, position.chunkPosY, position.chunkPosZ));
        }
        for (int i = 0; i < saved.size(); i++) {
            List<StoredRecord> records = read.get(saved.get(i));
            assertEquals(1, records.size());
            assertArrayEquals(
                new byte[] { (byte) i },
                records.get(0)
                    .decompress());
        }
        palettizedFolder.close();
    }

    /** Columns that are saved and read in one call have their own records, and a region file gets one batch. */
    @Test
    void columnsOfARegionAreOneBatch() throws IOException {
        final int GENERATED_COLUMNS = 40;
        final int RANGE = 80;
        // both sides of the border between two region files
        Set<ChunkCoordIntPair> positions = new LinkedHashSet<>(
            Arrays.asList(new ChunkCoordIntPair(31, 0), new ChunkCoordIntPair(32, 0), new ChunkCoordIntPair(-1, -1)));
        Random random = new Random(1);
        for (int i = 0; i < GENERATED_COLUMNS; i++) {
            positions.add(new ChunkCoordIntPair(random.nextInt(RANGE) - RANGE / 2, random.nextInt(RANGE) - RANGE / 2));
        }
        List<ChunkCoordIntPair> saved = new ArrayList<>(positions);
        Map<ChunkCoordIntPair, Map<RecordKey, byte[]>> columns = new LinkedHashMap<>();
        for (int i = 0; i < saved.size(); i++) {
            columns.put(saved.get(i), Collections.singletonMap(RecordKey.COLUMN, new byte[] { (byte) i }));
        }
        PalettizedFolder separate = new PalettizedFolder(folder.resolve("separate"), Collections.emptySet());

        palettizedFolder.writeColumns(columns, key -> true);
        for (Map.Entry<ChunkCoordIntPair, Map<RecordKey, byte[]>> column : columns.entrySet()) {
            separate.writeColumns(Collections.singletonMap(column.getKey(), column.getValue()), key -> true);
        }
        List<ChunkCoordIntPair> requested = new ArrayList<>(saved);
        // a column without a record in a file that exists, and one in a file that doesn't exist
        requested.add(new ChunkCoordIntPair(0, RANGE / 2));
        requested.add(new ChunkCoordIntPair(2000, 0));
        Map<ChunkCoordIntPair, List<StoredRecord>> read = palettizedFolder.readColumns(requested);

        String region = "r.0.0.palettized";
        long columnsInRegion = saved.stream()
            .filter(
                column -> FilePosition.ofRegion(column.chunkXPos, column.chunkZPos)
                    .equals(FilePosition.ofRegion(0, 0)))
            .count();
        assertEquals(
            (columnsInRegion - 1) * PalettizedFileFormat.BATCH_HEADER_BYTES,
            Files.size(
                folder.resolve("separate")
                    .resolve(region))
                - Files.size(folderPath.resolve(region)));
        assertEquals(new HashSet<>(saved), read.keySet());
        for (int i = 0; i < saved.size(); i++) {
            assertArrayEquals(
                new byte[] { (byte) i },
                read.get(saved.get(i))
                    .get(0)
                    .decompress());
        }
        palettizedFolder.close();
        separate.close();
    }

    private List<RecordKey> readSectionKeys(int sectionY) throws IOException {
        ChunkPosition section = new ChunkPosition(5, sectionY, 70);
        return palettizedFolder.readSections(Collections.singletonList(section))
            .getOrDefault(section, Collections.emptyList())
            .stream()
            .map(StoredRecord::key)
            .collect(Collectors.toList());
    }

    @Test
    void finishedSaveCompactsAFileThatIsDue() throws IOException {
        final int SAVES = 20;
        final int PAYLOAD_BYTES = (int) WorldFormatConfig.getMinDeadBytes() / 10;
        Random random = new Random(1);
        byte[] payload = new byte[PAYLOAD_BYTES];
        for (int save = 0; save < SAVES; save++) {
            random.nextBytes(payload);
            save(CHUNKS[0], payload.clone());
        }
        palettizedFolder.finishSave();
        assertTrue(Files.size(folderPath.resolve("r.0.0.palettized")) < 2 * PAYLOAD_BYTES);
        assertArrayEquals(payload, read(CHUNKS[0]));
        palettizedFolder.close();
    }

    /** A file with fewer dead bytes than live bytes isn't due for a compaction while the file is in use. */
    @Test
    void fileWithoutUseIsCompactedAndClosed() throws IOException {
        final int SAVES = 20;
        final int LIVE_BYTES = 1000;
        byte[] live = new byte[LIVE_BYTES];
        new Random(1).nextBytes(live);
        int[] neighbor = { 1, 0 };
        save(CHUNKS[0], live);
        save(neighbor, new byte[] { 1 });
        save(neighbor, new byte[] { 2 });
        for (int save = 0; save < SAVES; save++) {
            palettizedFolder.finishSave();
        }
        Path path = folderPath.resolve("r.0.0.palettized");
        ByteBuffer bytes = ByteBuffer.wrap(Files.readAllBytes(path));
        // only a closed file ends in a trailer
        assertEquals(
            PalettizedFileFormat.TRAILER_MARKER,
            bytes.getInt(bytes.capacity() - PalettizedFileFormat.TRAILER_BYTES));
        try (PalettizedFile file = PalettizedFile.open(path, false, Collections.emptySet())) {
            assertFalse(file.needsCompaction());
        }
        assertArrayEquals(live, read(CHUNKS[0]));
        assertArrayEquals(new byte[] { 2 }, read(neighbor));
        palettizedFolder.close();
    }

    /**
     * Reads of many files on several threads close the unchanged files used longest ago. A changed file stays open.
     */
    @Test
    void readsOfManyFilesCloseUnchangedFiles() throws Exception {
        final int REGIONS = 400;
        final int THREADS = 4;
        final int MAX_OPEN_FILES = 512;
        for (int region = 0; region < REGIONS; region++) {
            saveNumber(new int[] { region * PalettizedFileFormat.COLUMNS_PER_SIDE, 0 }, region);
        }
        assertEquals(2 * REGIONS, listOpenFiles().size());
        palettizedFolder.close();

        saveNumber(CHUNKS[0], REGIONS);
        ExecutorService threads = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> tasks = new ArrayList<>();
        for (int thread = 0; thread < THREADS; thread++) {
            tasks.add(threads.submit(() -> {
                for (int region = 1; region < REGIONS; region++) {
                    assertEquals(region, readNumber(new int[] { region * PalettizedFileFormat.COLUMNS_PER_SIDE, 0 }));
                }
                return null;
            }));
        }
        threads.shutdown();
        for (Future<?> task : tasks) {
            task.get();
        }

        // threads can open files while another thread closes files. The next open closes the files over the limit
        assertFalse(listOpenFiles().contains(FilePosition.ofRegion(PalettizedFileFormat.COLUMNS_PER_SIDE, 0)));
        assertEquals(1, readNumber(new int[] { PalettizedFileFormat.COLUMNS_PER_SIDE, 0 }));
        Set<FilePosition> open = listOpenFiles();
        assertTrue(open.size() <= MAX_OPEN_FILES, open.size() + " open files");
        assertTrue(open.contains(FilePosition.ofRegion(0, 0)));
        assertTrue(open.contains(FilePosition.ofZone(0, 0, 0)));
        assertEquals(REGIONS, readNumber(CHUNKS[0]));
        palettizedFolder.close();
        assertTrue(listOpenFiles().isEmpty());
    }

    @SuppressWarnings("unchecked")
    private Set<FilePosition> listOpenFiles() throws ReflectiveOperationException {
        Field files = PalettizedFolder.class.getDeclaredField("files");
        files.setAccessible(true);
        return ((Map<FilePosition, ?>) files.get(palettizedFolder)).keySet();
    }

    /**
     * Each read returns the records of one whole save, and the newest or a newer one than the last read, while other
     * threads save, compact and close the files.
     */
    @Test
    void readsDuringMaintenanceReturnWholeSaves() throws Exception {
        final int SAVES = 3000;
        final int READERS = 3;
        int[][] chunks = { { 0, 0 }, { 5, 9 }, { 40, 0 } };
        ExecutorService threads = Executors.newFixedThreadPool(READERS + 1);
        AtomicBoolean finished = new AtomicBoolean();
        List<Future<?>> tasks = new ArrayList<>();
        for (int[] chunk : chunks) {
            saveNumber(chunk, 0);
        }
        for (int i = 0; i < READERS; i++) {
            int[] chunk = chunks[i];
            tasks.add(threads.submit(() -> {
                int newest = 0;
                while (!finished.get()) {
                    int number = readNumber(chunk);
                    assertTrue(number >= newest);
                    newest = number;
                }
                return null;
            }));
        }
        tasks.add(threads.submit(() -> {
            for (int round = 0; !finished.get(); round++) {
                if (round % 4 == 0) {
                    palettizedFolder.close();
                } else {
                    palettizedFolder.finishSave();
                }
            }
            return null;
        }));
        try {
            for (int save = 1; save <= SAVES; save++) {
                saveNumber(chunks[save % chunks.length], save);
            }
        } finally {
            finished.set(true);
            threads.shutdown();
        }
        for (Future<?> task : tasks) {
            task.get();
        }
        for (int i = 0; i < chunks.length; i++) {
            assertEquals(SAVES - Math.floorMod(SAVES - i, chunks.length), readNumber(chunks[i]));
        }
        palettizedFolder.close();
    }

    private void saveNumber(int[] chunk, int number) throws IOException {
        final int SECTIONS = 4;
        byte[] payload = ByteBuffer.allocate(Integer.BYTES)
            .putInt(number)
            .array();
        Map<RecordKey, byte[]> payloads = new HashMap<>();
        payloads.put(RecordKey.COLUMN, payload);
        for (int y = 0; y < SECTIONS; y++) {
            payloads.put(RecordKey.createTerrain(y), payload);
        }
        palettizedFolder.write(chunk[0], chunk[1], payloads, key -> true);
    }

    private int readNumber(int[] chunk) throws IOException {
        Set<Integer> numbers = new HashSet<>();
        for (StoredRecord record : palettizedFolder.read(chunk[0], chunk[1])) {
            numbers.add(
                ByteBuffer.wrap(record.decompress())
                    .getInt());
        }
        assertEquals(1, numbers.size());
        return numbers.iterator()
            .next();
    }

    private List<FileTime> listModifiedTimes(String prefix) throws IOException {
        List<FileTime> times = new ArrayList<>();
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(folderPath, prefix + "*")) {
            for (Path path : paths) {
                times.add(Files.getLastModifiedTime(path));
            }
        }
        return times;
    }

    private void save(int[] chunk, byte[] payload) throws IOException {
        palettizedFolder.write(chunk[0], chunk[1], Collections.singletonMap(RecordKey.COLUMN, payload), key -> true);
    }

    private byte[] read(int[] chunk) throws IOException {
        return palettizedFolder.read(chunk[0], chunk[1])
            .get(0)
            .decompress();
    }
}
