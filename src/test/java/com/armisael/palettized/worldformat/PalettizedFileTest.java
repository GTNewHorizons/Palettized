package com.armisael.palettized.worldformat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks that a {@link PalettizedFile} returns the last whole save of each column, however the file was closed. */
class PalettizedFileTest {

    private static final String[] MANAGERS = { "first:data", "second:data", "second:other" };
    private static final Set<String> INSTALLED = new HashSet<>(Arrays.asList(MANAGERS));
    // the corners of a file, and two columns inside the file whose records can be in one group
    private static final int[][] COLUMNS = { { 0, 0 }, { 31, 0 }, { 0, 31 }, { 31, 31 }, { 12, 7 }, { 13, 4 } };

    @TempDir
    Path folder;
    private Path path;

    @BeforeEach
    void createPath() {
        path = folder.resolve("z.0.0.0.palettized");
    }

    /**
     * Saves, compactions, clean closes and crashes in a random order. After a clean close the index comes from the
     * trailer, and after a crash from a scan. None of these damage the file.
     */
    @ParameterizedTest
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8 })
    void lastSaveOfEachColumnReadsBack(long seed) throws IOException {
        final int STEPS = 120;
        Random random = new Random(seed);
        boolean hasSections = seed % 2 == 0;
        Model model = new Model(hasSections);
        PalettizedFile palettizedFile = PalettizedFile.open(path, hasSections, INSTALLED);
        for (int step = 0; step < STEPS; step++) {
            switch (random.nextInt(11)) {
                case 0 -> {
                    palettizedFile.close();
                    palettizedFile = PalettizedFile.open(path, hasSections, INSTALLED);
                }
                case 1 -> {
                    byte[] withoutTrailer = Files.readAllBytes(path);
                    palettizedFile.close();
                    Files.write(path, withoutTrailer);
                    palettizedFile = PalettizedFile.open(path, hasSections, INSTALLED);
                }
                case 2 -> {
                    palettizedFile.compact(false);
                    assertFalse(palettizedFile.needsCompaction());
                }
                case 3 -> palettizedFile.compact(true);
                case 4 -> {
                    palettizedFile.compact(false);
                    byte[] withoutLastSave = Files.readAllBytes(path);
                    model.save(palettizedFile, random);
                    byte[] withLastSave = Files.readAllBytes(path);
                    palettizedFile.compact(false);
                    byte[] copy = Files.readAllBytes(path);
                    palettizedFile.close();
                    CopyState[] states = CopyState.values();
                    leaveCopy(states[random.nextInt(states.length)], withoutLastSave, withLastSave, copy);
                    palettizedFile = PalettizedFile.open(path, hasSections, INSTALLED);
                    Files.deleteIfExists(getCopyPath());
                }
                default -> model.save(palettizedFile, random);
            }
            model.check(palettizedFile);
        }
        palettizedFile.close();
        assertFalse(Files.exists(path.resolveSibling(path.getFileName() + ".damaged")));
    }

    private void leaveCopy(CopyState state, byte[] withoutLastSave, byte[] withLastSave, byte[] copy)
        throws IOException {
        final int AGE_MILLIS = 1000;
        Files.write(path, state == CopyState.WHOLE ? withoutLastSave : withLastSave);
        if (state == CopyState.DAMAGED) {
            copy[PalettizedFileFormat.HEADER_BYTES + PalettizedFileFormat.BATCH_HEADER_BYTES] ^= 0x55;
        }
        if (state == CopyState.UNREADABLE) {
            Files.createDirectory(getCopyPath());
        } else {
            Files.write(getCopyPath(), state == CopyState.OLDER ? withoutLastSave : copy);
        }
        long fileMillis = Files.getLastModifiedTime(path)
            .toMillis();
        long copyMillis = fileMillis + (state == CopyState.OLDER ? -AGE_MILLIS : AGE_MILLIS);
        Files.setLastModifiedTime(getCopyPath(), FileTime.fromMillis(copyMillis));
    }

    private Path getCopyPath() {
        return path.resolveSibling(path.getFileName() + ".tmp");
    }

    /**
     * A file cut at any byte has the saves whose batches are whole. The cuts are next to the end of each batch and of
     * the file, and at a sample of the bytes between.
     */
    @Test
    void cutFileKeepsTheWholeSaves() throws IOException {
        final int SAVES = 3;
        final int SAMPLED_BYTES = 13;
        Random random = new Random(1);
        Model model = new Model(true);
        List<Model> models = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            for (int save = 0; save < SAVES; save++) {
                models.add(model.copy());
                ends.add(Files.size(path));
                model.save(palettizedFile, random);
            }
        }
        byte[] whole = Files.readAllBytes(path);
        models.add(model);
        ends.add(findIndexStart(whole));

        Path cut = folder.resolve("cut.palettized");
        for (int length = 0; length < whole.length; length++) {
            if (length % SAMPLED_BYTES != 0 && !isNextToAnEnd(length, ends) && length != whole.length - 1) {
                continue;
            }
            Files.write(cut, Arrays.copyOf(whole, length));
            int wholeSaves = 0;
            while (wholeSaves + 1 < ends.size() && ends.get(wholeSaves + 1) <= length) {
                wholeSaves++;
            }
            try (PalettizedFile palettizedFile = PalettizedFile.open(cut, true, INSTALLED)) {
                models.get(wholeSaves)
                    .check(palettizedFile);
            }
        }
    }

    private static boolean isNextToAnEnd(int length, List<Long> ends) {
        for (long end : ends) {
            if (Math.abs(length - end) <= 1) {
                return true;
            }
        }
        return false;
    }

    private static long findIndexStart(byte[] file) {
        final int POINTER_OFFSET = 12;
        return ByteBuffer.wrap(file)
            .getInt(file.length - POINTER_OFFSET);
    }

    /**
     * Damage in one batch loses the changes of that batch, and the batches after it still load. The damaged file is
     * copied.
     */
    @ParameterizedTest
    @ValueSource(ints = { 0, 5, 12, 40 })
    void damagedBatchIsSkipped(int damagedOffset) throws IOException {
        final int SAVES = 5;
        final int DAMAGED_SAVE = 2;
        Random random = new Random(damagedOffset);
        Model model = new Model(true);
        Model expected = new Model(true);
        long damagedStart = 0;
        PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED);
        // the names of the managers are in the first batch that has a manager's record
        Map<RecordKey, byte[]> managerData = new HashMap<>();
        for (String manager : MANAGERS) {
            managerData.put(RecordKey.createManagerData(manager, 0), new byte[] { 1 });
        }
        palettizedFile.write(1, 1, managerData, key -> true);
        for (int save = 0; save < SAVES; save++) {
            Model before = model.copy();
            if (save == DAMAGED_SAVE) {
                damagedStart = Files.size(path);
            }
            model.save(palettizedFile, random);
            if (save != DAMAGED_SAVE) {
                expected.applyChanges(before, model);
            }
        }
        byte[] file = Files.readAllBytes(path);
        palettizedFile.close();
        file[(int) damagedStart + damagedOffset] ^= 0x55;
        Files.write(path, file);

        try (PalettizedFile damaged = PalettizedFile.open(path, true, INSTALLED)) {
            expected.check(damaged);
        }
        assertArrayEquals(file, Files.readAllBytes(path.resolveSibling(path.getFileName() + ".damaged")));
    }

    /** Saves on another thread during the copy of a compaction are in the compacted file. */
    @Test
    void savesDuringACompactionAreKept() throws Exception {
        final int SAVES = 400;
        Random random = new Random(1);
        Model model = new Model(true);
        ExecutorService writer = Executors.newSingleThreadExecutor();
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            Future<?> saves = writer.submit(() -> {
                for (int save = 0; save < SAVES; save++) {
                    model.save(palettizedFile, random);
                }
                return null;
            });
            for (boolean isInUse = false; !saves.isDone(); isInUse = !isInUse) {
                palettizedFile.compact(isInUse);
                palettizedFile.flush();
            }
            saves.get();
            model.check(palettizedFile);
        } finally {
            writer.shutdownNow();
        }
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            model.check(palettizedFile);
        }
    }

    /** The largest payloads don't fit in one group together, and their file isn't read whole. */
    @ParameterizedTest
    @ValueSource(ints = { 1_000, 100_000, 1_100_000 })
    void compactionStoresSimilarColumnsTogether(int payloadBytes) throws IOException {
        final int AREA_SIDE = 4;
        final int CHANGED_BYTES = 10;
        RecordKey key = RecordKey.createContents(0);
        Random random = new Random(payloadBytes);
        byte[] similar = new byte[payloadBytes];
        random.nextBytes(similar);
        Map<Integer, byte[]> payloads = new HashMap<>();
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            for (int column = 0; column < AREA_SIDE * AREA_SIDE; column++) {
                byte[] payload = similar.clone();
                for (int change = 0; change < CHANGED_BYTES; change++) {
                    payload[random.nextInt(payloadBytes)]++;
                }
                payloads.put(column, payload);
                Map<RecordKey, byte[]> written = Collections.singletonMap(key, payload);
                palettizedFile.write(column / AREA_SIDE, column % AREA_SIDE, written, replaced -> true);
            }
            long ungroupedSize = Files.size(path);
            palettizedFile.compact(false);
            long groupedSize = Files.size(path);
            boolean fitsInAGroup = payloadBytes * 2 < GroupedCopy.MAX_GROUP_BYTES;
            assertTrue(groupedSize < (fitsInAGroup ? ungroupedSize * 2 / 3 : ungroupedSize * 11 / 10));

            byte[] changed = payloads.get(0);
            changed[0]++;
            palettizedFile.write(0, 0, Collections.singletonMap(key, changed), replaced -> true);
            palettizedFile.compact(true);
            assertTrue(palettizedFile.needsCompaction());
            palettizedFile.compact(false);
            long compactedSize = Files.size(path);
            assertTrue(compactedSize <= groupedSize * 11 / 10);
            palettizedFile.close();
            assertEquals(compactedSize, Files.size(path));
        }
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            // needsCompaction() returns true after a scan of the batches
            assertFalse(palettizedFile.needsCompaction());
            for (Map.Entry<Integer, byte[]> payload : payloads.entrySet()) {
                int column = payload.getKey();
                Map<RecordKey, byte[]> read = readPayloads(palettizedFile, column / AREA_SIDE, column % AREA_SIDE);
                assertArrayEquals(payload.getValue(), read.get(key));
            }
        }
    }

    @Test
    void unchangedSaveDoesNotGrowTheFile() throws IOException {
        Map<RecordKey, byte[]> payloads = createPayloads(new Random(1), true);
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            palettizedFile.write(0, 0, payloads, key -> true);
            long size = Files.size(path);
            palettizedFile.write(0, 0, payloads, key -> true);
            assertEquals(size, Files.size(path));
        }
    }

    /**
     * A damaged local column, alone or in a group, doesn't read as missing sections. Reads throw until the next write
     * of the column.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void damagedLocalColumnIsNotMissing(boolean isGrouped) throws IOException {
        Map<RecordKey, byte[]> tags = Collections.singletonMap(RecordKey.createSectionTags(3), new byte[] { 1 });
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            palettizedFile.write(0, 0, tags, key -> true);
            if (isGrouped) {
                palettizedFile.write(3, 3, tags, key -> true);
                palettizedFile.compact(false);
            }
        }
        byte[] file = Files.readAllBytes(path);
        // damage the first byte of the frame that has the local column
        file[PalettizedFileFormat.HEADER_BYTES + PalettizedFileFormat.BATCH_HEADER_BYTES
            + PalettizedFileFormat.RECORD_HEADER_BYTES] ^= 0x55;
        Files.write(path, file);
        RecordKey terrain = RecordKey.createTerrain(0);
        byte[] withoutTrailer;
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertThrows(IOException.class, () -> palettizedFile.read(0, 0));
            for (byte value = 1; value <= 2; value++) {
                palettizedFile.write(0, 1, Collections.singletonMap(terrain, new byte[] { value }), key -> true);
            }
            palettizedFile.compact(false);
            withoutTrailer = Files.readAllBytes(path);
        }
        Files.write(path, withoutTrailer);
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertEquals(Collections.singleton(terrain), readPayloads(palettizedFile, 0, 1).keySet());
            assertThrows(IOException.class, () -> palettizedFile.read(0, 0));
            assertThrows(IOException.class, () -> palettizedFile.hasSection(0, 0, 3));
            palettizedFile.write(0, 0, tags, key -> true);
            assertEquals(tags.keySet(), readPayloads(palettizedFile, 0, 0).keySet());
        }
    }

    /**
     * The next save of the same payload replaces the damaged member, so the file stays open after the read. A scan of
     * the damaged file loses only its area.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void damagedMemberIsLeftOut(boolean isKeyDamaged) throws IOException {
        final int PAYLOAD_BYTES = 1000;
        final int MEMBERS = 3;
        final int KEY_OFFSET = Integer.BYTES + 1;
        final int MEMBER_HEADER_BYTES = 9;
        RecordKey key = RecordKey.createTerrain(0);
        Random random = new Random(1);
        List<byte[]> payloads = new ArrayList<>();
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            for (int z = 0; z < MEMBERS; z++) {
                byte[] payload = new byte[PAYLOAD_BYTES];
                random.nextBytes(payload);
                payloads.add(payload);
                palettizedFile.write(0, z, Collections.singletonMap(key, payload), replaced -> true);
            }
            palettizedFile.write(31, 31, Collections.singletonMap(key, payloads.get(0)), replaced -> true);
            palettizedFile.compact(false);
        }
        byte[] file = Files.readAllBytes(path);
        // zstd stores random bytes as they are
        int firstPayload = findBytes(file, payloads.get(0));
        int groupStart = firstPayload - Integer.BYTES - MEMBERS * MEMBER_HEADER_BYTES;
        file[isKeyDamaged ? groupStart + KEY_OFFSET : firstPayload] ^= 0x55;
        Files.write(path, file);

        byte[] withoutTrailer;
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertThrows(IOException.class, () -> readPayloads(palettizedFile, 0, 0));
            palettizedFile.closeIfUnchanged();
            assertFalse(palettizedFile.isClosed());
            palettizedFile.write(0, 1, Collections.singletonMap(key, new byte[] { 1 }), replaced -> true);
            palettizedFile.compact(false);
            withoutTrailer = Files.readAllBytes(path);
        }
        Files.write(path, withoutTrailer);
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertThrows(IOException.class, () -> readPayloads(palettizedFile, 0, 0));
            assertArrayEquals(new byte[] { 1 }, readPayloads(palettizedFile, 0, 1).get(key));
            assertArrayEquals(payloads.get(2), readPayloads(palettizedFile, 0, 2).get(key));
            palettizedFile.write(0, 0, Collections.singletonMap(key, payloads.get(0)), replaced -> true);
            assertArrayEquals(payloads.get(0), readPayloads(palettizedFile, 0, 0).get(key));
        }

        Files.write(path, Arrays.copyOf(file, file.length - 1));
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertTrue(readPayloads(palettizedFile, 0, 2).isEmpty());
            assertArrayEquals(payloads.get(0), readPayloads(palettizedFile, 31, 31).get(key));
        }
    }

    private static int findBytes(byte[] file, byte[] bytes) {
        for (int start = 0; start + bytes.length <= file.length; start++) {
            if (Arrays.equals(bytes, Arrays.copyOfRange(file, start, start + bytes.length))) {
                return start;
            }
        }
        throw new AssertionError("The file doesn't have the bytes");
    }

    /** A save keeps the tags of the other sections in the column. When reading those tags fails, the save fails too. */
    @Test
    void failedReadDoesNotDropTheTagsOfOtherSections() throws IOException {
        RecordKey saved = RecordKey.createSectionTags(3);
        Map<RecordKey, byte[]> tags = new HashMap<>();
        tags.put(saved, new byte[] { 1 });
        tags.put(RecordKey.createSectionTags(4), new byte[] { 2 });
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            palettizedFile.write(0, 0, tags, key -> true);
        }
        byte[] file = Files.readAllBytes(path);
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            try (RandomAccessFile cut = new RandomAccessFile(path.toFile(), "rw")) {
                cut.setLength(PalettizedFileFormat.HEADER_BYTES);
            }
            Map<RecordKey, byte[]> changed = Collections.singletonMap(saved, new byte[] { 5 });
            assertThrows(IOException.class, () -> palettizedFile.write(0, 0, changed, saved::equals));
            Files.write(path, file);
            palettizedFile.write(0, 0, changed, saved::equals);
            assertEquals(tags.keySet(), readPayloads(palettizedFile, 0, 0).keySet());
        }
    }

    @Test
    void recordOfTheOtherKindIsRejected() throws IOException {
        Map<RecordKey, byte[]> column = Collections.singletonMap(RecordKey.COLUMN, new byte[] { 1 });
        Map<RecordKey, byte[]> section = Collections.singletonMap(RecordKey.createTerrain(0), new byte[] { 1 });
        try (PalettizedFile sections = PalettizedFile.open(path, true, INSTALLED)) {
            assertThrows(IllegalArgumentException.class, () -> sections.write(0, 0, column, key -> true));
        }
        try (PalettizedFile columns = PalettizedFile.open(folder.resolve("r.0.0.palettized"), false, INSTALLED)) {
            assertThrows(IllegalArgumentException.class, () -> columns.write(0, 0, section, key -> true));
        }
    }

    /** The records of a removed manager come back with the manager, until a compaction drops them. */
    @Test
    void compactionDropsTheRecordsOfARemovedManager() throws IOException {
        Set<String> remaining = Collections.singleton(MANAGERS[1]);
        RecordKey removedKey = RecordKey.createManagerData(MANAGERS[0], 0);
        RecordKey remainingKey = RecordKey.createManagerData(MANAGERS[1], 3);
        Map<RecordKey, byte[]> payloads = new HashMap<>();
        payloads.put(removedKey, new byte[] { 1 });
        payloads.put(remainingKey, new byte[] { 2 });
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            palettizedFile.write(0, 0, payloads, key -> true);
        }
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, remaining)) {
            assertEquals(Collections.singleton(remainingKey), readPayloads(palettizedFile, 0, 0).keySet());
        }
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertEquals(payloads.keySet(), readPayloads(palettizedFile, 0, 0).keySet());
        }
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, remaining)) {
            assertTrue(palettizedFile.needsCompaction());
            palettizedFile.compact(false);
        }
        try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
            assertEquals(Collections.singleton(remainingKey), readPayloads(palettizedFile, 0, 0).keySet());
        }
    }

    /** After a power loss, a new file can have its length and only zeros. */
    @Test
    void fileOfZerosIsUsedAsANewFile() throws IOException {
        final int LENGTH = 5000;
        Files.write(path, new byte[LENGTH]);
        Model model = new Model(true);
        for (int opening = 0; opening < 2; opening++) {
            try (PalettizedFile palettizedFile = PalettizedFile.open(path, true, INSTALLED)) {
                model.check(palettizedFile);
                model.save(palettizedFile, new Random(opening));
                model.check(palettizedFile);
            }
        }
    }

    /** Returns payloads of sections, or of the whole column. The first key always has a payload. */
    private static Map<RecordKey, byte[]> createPayloads(Random random, boolean hasSections) {
        final int SECTIONS = 32;
        final int MAX_BYTES = 60;
        List<RecordKey> keys = new ArrayList<>();
        if (hasSections) {
            for (int y : new int[] { 0, random.nextInt(SECTIONS), SECTIONS - 1 }) {
                keys.add(RecordKey.createTerrain(y));
                keys.add(RecordKey.createContents(y));
                keys.add(RecordKey.createSectionTags(y));
                keys.add(RecordKey.createManagerData(MANAGERS[random.nextInt(MANAGERS.length)], y));
            }
        } else {
            String manager = MANAGERS[random.nextInt(MANAGERS.length)];
            keys.add(RecordKey.COLUMN);
            keys.add(RecordKey.createManagerData(manager, RecordKey.WHOLE_COLUMN));
        }
        Map<RecordKey, byte[]> payloads = new HashMap<>();
        for (RecordKey key : keys) {
            byte[] payload = new byte[1 + random.nextInt(MAX_BYTES)];
            random.nextBytes(payload);
            if (key.equals(keys.get(0)) || random.nextBoolean()) {
                payloads.put(key, payload);
            }
        }
        return payloads;
    }

    private static Map<RecordKey, byte[]> readPayloads(PalettizedFile palettizedFile, int x, int z) throws IOException {
        Map<RecordKey, byte[]> payloads = new HashMap<>();
        for (StoredRecord record : palettizedFile.read(x, z)) {
            payloads.put(record.key(), record.decompress());
        }
        return payloads;
    }

    private enum CopyState {
        WHOLE,
        DAMAGED,
        OLDER,
        UNREADABLE
    }

    /** The payloads that each column of a Palettized file should have. */
    private static final class Model {

        private final List<Map<RecordKey, byte[]>> columns = new ArrayList<>();

        private final boolean hasSections;

        Model(boolean hasSections) {
            this.hasSections = hasSections;
            for (int i = 0; i < COLUMNS.length; i++) {
                columns.add(new HashMap<>());
            }
        }

        Model copy() {
            Model copy = new Model(hasSections);
            for (int i = 0; i < COLUMNS.length; i++) {
                copy.columns.get(i)
                    .putAll(columns.get(i));
            }
            return copy;
        }

        /** Saves new payloads to a random column. A part of the column's payloads stays the same. */
        void save(PalettizedFile palettizedFile, Random random) throws IOException {
            int column = random.nextInt(COLUMNS.length);
            Map<RecordKey, byte[]> payloads = createPayloads(random, hasSections);
            for (Map.Entry<RecordKey, byte[]> current : columns.get(column)
                .entrySet()) {
                if (random.nextBoolean()) {
                    payloads.put(current.getKey(), current.getValue());
                }
            }
            palettizedFile.write(COLUMNS[column][0], COLUMNS[column][1], payloads, key -> true);
            columns.set(column, payloads);
        }

        /** Applies the differences between two models to this model. */
        void applyChanges(Model before, Model after) {
            for (int i = 0; i < COLUMNS.length; i++) {
                Map<RecordKey, byte[]> old = before.columns.get(i);
                Map<RecordKey, byte[]> changed = after.columns.get(i);
                for (RecordKey key : old.keySet()) {
                    if (!changed.containsKey(key)) {
                        columns.get(i)
                            .remove(key);
                    }
                }
                for (Map.Entry<RecordKey, byte[]> payload : changed.entrySet()) {
                    if (!Arrays.equals(payload.getValue(), old.get(payload.getKey()))) {
                        columns.get(i)
                            .put(payload.getKey(), payload.getValue());
                    }
                }
                // the tags of a column are one record, so a later save has the tags of a skipped batch too
                if (!selectTags(old).equals(selectTags(changed))) {
                    columns.get(i)
                        .keySet()
                        .removeIf(key -> key.type() == RecordType.LOCAL_COLUMN);
                    columns.get(i)
                        .putAll(selectTags(changed));
                }
            }
        }

        private static Map<RecordKey, byte[]> selectTags(Map<RecordKey, byte[]> payloads) {
            Map<RecordKey, byte[]> tags = new HashMap<>(payloads);
            tags.keySet()
                .removeIf(key -> key.type() != RecordType.LOCAL_COLUMN);
            return tags;
        }

        void check(PalettizedFile palettizedFile) throws IOException {
            for (int i = 0; i < COLUMNS.length; i++) {
                int x = COLUMNS[i][0];
                int z = COLUMNS[i][1];
                Map<RecordKey, byte[]> expected = columns.get(i);
                Map<RecordKey, byte[]> read = readPayloads(palettizedFile, x, z);
                assertEquals(expected.keySet(), read.keySet());
                for (Map.Entry<RecordKey, byte[]> payload : expected.entrySet()) {
                    assertArrayEquals(payload.getValue(), read.get(payload.getKey()));
                }
                assertEquals(expected.containsKey(RecordKey.COLUMN), palettizedFile.hasColumn(x, z));
                if (hasSections) {
                    Set<Integer> sections = new HashSet<>();
                    for (RecordKey key : expected.keySet()) {
                        sections.add(key.sectionY());
                    }
                    assertEquals(sections, palettizedFile.listSections(x, z));
                }
            }
        }
    }
}
