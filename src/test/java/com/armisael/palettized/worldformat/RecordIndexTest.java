package com.armisael.palettized.worldformat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Random;
import java.util.SortedMap;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/** Checks that {@link RecordIndex} has the entries of a sorted map after the same changes. */
class RecordIndexTest {

    @Test
    void indexEqualsASortedMap() {
        final int CHANGES = 20_000;
        final int KEYS = 500;
        final int MAX_SELECTED_KEYS = 3;
        final double REMOVE_CHANCE = 0.4;
        // the keys are larger than an int
        final int KEY_SHIFT = 31;
        // the unsigned positions of a file of 4 GiB
        final long[] BOUNDARY_STARTS = { 0, Integer.MAX_VALUE, 1L << 31, PalettizedFileFormat.MAX_FILE_BYTES - 1 };
        Random random = new Random(1);
        RecordGroup group = new RecordGroup(8, 100, 2);
        SortedMap<Long, RecordLocation> expected = new TreeMap<>();
        RecordIndex index = new RecordIndex(0);
        for (int change = 0; change < CHANGES; change++) {
            long key = (long) random.nextInt(KEYS) << KEY_SHIFT;
            if (random.nextDouble() < REMOVE_CHANCE) {
                assertEquals(expected.remove(key), index.remove(key));
            } else {
                RecordLocation location = new RecordLocation(
                    BOUNDARY_STARTS[change % BOUNDARY_STARTS.length],
                    random.nextInt(),
                    PalettizedFileFormat.hashPayload(new byte[] { (byte) change }),
                    random.nextBoolean() ? group : null);
                assertEquals(expected.put(key, location), index.put(key, location));
            }
            assertEquals(expected.get(key), index.get(key));

            int first = random.nextInt(KEYS);
            long firstKey = (long) first << KEY_SHIFT;
            long endKey = (long) (first + random.nextInt(MAX_SELECTED_KEYS + 1)) << KEY_SHIFT;
            assertEquals(
                new ArrayList<>(
                    expected.subMap(firstKey, endKey)
                        .entrySet()),
                index.select(firstKey, endKey));
        }
        assertEquals(expected, index.toMap());
        assertEquals(expected.size(), index.size());
    }
}
