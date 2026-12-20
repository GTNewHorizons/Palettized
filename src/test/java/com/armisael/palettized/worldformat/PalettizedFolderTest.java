package com.armisael.palettized.worldformat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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

    @Test
    void chunksReadBackAfterAClose() throws IOException {
        for (int i = 0; i < CHUNKS.length; i++) {
            assertFalse(palettizedFolder.hasChunk(CHUNKS[i][0], CHUNKS[i][1]));
            save(CHUNKS[i], new byte[] { (byte) i });
        }
        palettizedFolder.close();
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

    /** A read of a chunk that isn't saved doesn't create a file. */
    @Test
    void missingChunkReadsAsEmpty() throws IOException {
        assertTrue(
            palettizedFolder.read(0, 0)
                .isEmpty());
        assertFalse(Files.exists(folderPath));
    }

    @Test
    void sectionRecordsGoToTheZoneFile() throws IOException {
        RecordKey terrain = RecordKey.createTerrain(3);
        Map<RecordKey, byte[]> payloads = new HashMap<>();
        payloads.put(RecordKey.COLUMN, new byte[] { 1 });
        payloads.put(terrain, new byte[] { 2 });
        palettizedFolder.write(5, 70, payloads, key -> true);
        palettizedFolder.close();

        assertEquals(Collections.singletonList(RecordKey.COLUMN), readKeys("r.0.2.palettized"));
        assertEquals(Collections.singletonList(terrain), readKeys("z.0.0.2.palettized"));
    }

    /** A mod can save a column and each of its sections on their own, at any height. */
    @Test
    void sectionIsSavedInTheZoneOfItsHeight() throws IOException {
        final int HIGH_SECTION = 35;
        final int LOW_SECTION = -1;
        palettizedFolder.writeColumn(5, 70, Collections.singletonMap(RecordKey.COLUMN, new byte[] { 1 }), key -> true);
        Map<RecordKey, byte[]> high = new HashMap<>();
        high.put(RecordKey.createTerrain(3), new byte[] { 2 });
        high.put(RecordKey.createContents(3), new byte[] { 3 });
        palettizedFolder.writeSection(5, HIGH_SECTION, 70, high);
        RecordKey low = RecordKey.createContents(31);
        palettizedFolder.writeSection(5, LOW_SECTION, 70, Collections.singletonMap(low, new byte[] { 4 }));
        // the section next to it in the zone stays
        palettizedFolder.writeSection(
            5,
            HIGH_SECTION + 1,
            70,
            Collections.singletonMap(RecordKey.createTerrain(4), new byte[] { 5 }));
        high.remove(RecordKey.createContents(3));
        palettizedFolder.writeSection(5, HIGH_SECTION, 70, high);
        palettizedFolder.close();

        assertEquals(Collections.singletonList(RecordKey.createTerrain(3)), readSectionKeys(HIGH_SECTION));
        assertEquals(Collections.singletonList(low), readSectionKeys(LOW_SECTION));
        assertFalse(palettizedFolder.hasSection(5, 3, 70));
        assertTrue(palettizedFolder.hasSection(5, LOW_SECTION, 70));
        assertTrue(Files.exists(folderPath.resolve("z.0.1.2.palettized")));
        assertTrue(Files.exists(folderPath.resolve("z.0.-1.2.palettized")));
        assertEquals(
            new HashSet<>(
                Arrays.asList(
                    new ChunkPosition(5, HIGH_SECTION, 70),
                    new ChunkPosition(5, HIGH_SECTION + 1, 70),
                    new ChunkPosition(5, LOW_SECTION, 70))),
            new HashSet<>(palettizedFolder.listSections()));
        assertEquals(
            Collections.singletonList(RecordKey.COLUMN),
            palettizedFolder.read(5, 70)
                .stream()
                .map(StoredRecord::key)
                .collect(Collectors.toList()));
        palettizedFolder.close();
    }

    private List<RecordKey> readSectionKeys(int sectionY) throws IOException {
        return palettizedFolder.readSection(5, sectionY, 70)
            .stream()
            .map(StoredRecord::key)
            .collect(Collectors.toList());
    }

    private List<RecordKey> readKeys(String fileName) throws IOException {
        try (PalettizedFile file = PalettizedFile
            .open(folderPath.resolve(fileName), fileName.startsWith("z."), Collections.emptySet())) {
            return file.read(5, 6)
                .stream()
                .map(StoredRecord::key)
                .collect(Collectors.toList());
        }
    }

    @Test
    void finishedSaveCompactsAFileThatIsDue() throws IOException {
        final int SAVES = 20;
        final int PAYLOAD_BYTES = 1000;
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

    /** Windows doesn't delete a file that is open, and a file without a trailer isn't closed. */
    @Test
    void fileWithoutUseIsClosed() throws IOException {
        final int SAVES = 20;
        save(CHUNKS[0], new byte[] { 1 });
        Path file = folderPath.resolve("r.0.0.palettized");
        long openSize = Files.size(file);
        for (int save = 0; save < SAVES; save++) {
            palettizedFolder.finishSave();
        }
        assertTrue(Files.size(file) > openSize);
        assertArrayEquals(new byte[] { 1 }, read(CHUNKS[0]));
        palettizedFolder.close();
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

    private void save(int[] chunk, byte[] payload) throws IOException {
        palettizedFolder.write(chunk[0], chunk[1], Collections.singletonMap(RecordKey.COLUMN, payload), key -> true);
    }

    private byte[] read(int[] chunk) throws IOException {
        return palettizedFolder.read(chunk[0], chunk[1])
            .get(0)
            .decompress();
    }
}
