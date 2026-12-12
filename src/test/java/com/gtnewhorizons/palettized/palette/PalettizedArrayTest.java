package com.gtnewhorizons.palettized.palette;

import static com.gtnewhorizons.palettized.palette.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Checks {@link PalettizedArray} against a plain int array over random writes. */
class PalettizedArrayTest {

    private static final int SECTION_SIZE = 4096;
    private static final long SEED = 1;

    static Stream<Arguments> valuePools() {
        final int SMALL_MAX_VALUE = 1 << 12;
        return TestArrays.createValuePools(SMALL_MAX_VALUE, Integer.MAX_VALUE);
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void getReturnsTheLastValueSet(int distinctValues, int maxValue) {
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] expected = new int[SECTION_SIZE];
        Arrays.fill(expected, pool[0]);
        PalettizedArray array = new PalettizedArray(SECTION_SIZE, pool[0], Integer::valueOf);

        array = writeRandomValues(random, array, expected, pool);

        for (int i = 0; i < SECTION_SIZE; i++) {
            assertEquals(expected[i], array.get(i));
            assertEquals(Integer.valueOf(expected[i]), array.getObject(i));
        }
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void arrayBuiltFromValuesReturnsThemAndTakesWrites(int distinctValues, int maxValue) {
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] expected = fillFromPool(pool);
        PalettizedArray array = PalettizedArray.copyOf(expected.clone(), Integer::valueOf);

        assertArrayEquals(expected, readValues(array, SECTION_SIZE));
        array = writeRandomValues(random, array, expected, pool);

        assertArrayEquals(expected, readValues(array, SECTION_SIZE));
        for (int i = 0; i < SECTION_SIZE; i++) {
            assertEquals(Integer.valueOf(expected[i]), array.getObject(i));
        }
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void objectSetWritesTheValueOfTheObject(int distinctValues, int maxValue) {
        final int WRITES = 20_000;
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] expected = fillFromPool(pool);
        // one object per value, so identity matches value
        Map<Integer, Object> objectOfValue = new HashMap<>();
        PalettizedArray array = PalettizedArray
            .copyOf(expected.clone(), value -> objectOfValue.computeIfAbsent(value, unused -> new Object()));

        for (int write = 0; write < WRITES; write++) {
            int index = random.nextInt(SECTION_SIZE);
            int from = random.nextInt(SECTION_SIZE);
            Object object = array.getObject(from);
            if (!array.trySetObject(index, object)) {
                array = array.set(index, expected[from]);
            }
            expected[index] = expected[from];
        }
        assertArrayEquals(expected, readValues(array, SECTION_SIZE));
    }

    /**
     * The count of a palette index is the number of entries with the index's palette value, in a pass for the index
     * and in one pass for every index. An array whose words store the values themselves has no palette index to count.
     */
    @ParameterizedTest
    @MethodSource("valuePools")
    void entriesWithIndexAreTheEntriesOfThatPaletteValue(int distinctValues, int maxValue) {
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] values = new int[SECTION_SIZE];
        for (int i = 0; i < SECTION_SIZE; i++) {
            values[i] = pool[random.nextInt(pool.length)];
        }
        PalettizedArray array = PalettizedArray.copyOf(values, null);

        int[] palette = array.copyPalette();

        if (palette == null) {
            assertThrows(IllegalStateException.class, () -> array.countEntriesWithIndex(0));
            assertThrows(IllegalStateException.class, () -> array.countEntriesPerIndex(new int[1]));
            return;
        }
        int[] counts = new int[1 << array.getBits()];
        array.countEntriesPerIndex(counts);
        for (int i = 0; i < palette.length; i++) {
            int entries = 0;
            for (int value : values) {
                entries += value == palette[i] ? 1 : 0;
            }
            assertEquals(entries, array.countEntriesWithIndex(i));
            assertEquals(entries, counts[i]);
        }
    }

    @Test
    void unusedValuesDoNotGrowThePalette() {
        final int CHANGES = 10_000;
        final int STATES_IN_USE = 4;
        // the states in use, the value written last, and the value being added, in a power of 2
        final int MAX_BITS = 4;
        Random random = new Random(SEED);
        int[] expected = new int[SECTION_SIZE];
        PalettizedArray array = new PalettizedArray(SECTION_SIZE, 0, Integer::valueOf);

        // each change writes a value that later writes don't use, then the final value
        for (int change = 0; change < CHANGES; change++) {
            int index = random.nextInt(SECTION_SIZE);
            int value = random.nextInt(STATES_IN_USE);
            array = array.set(index, STATES_IN_USE + change)
                .set(index, value);
            expected[index] = value;
            assertTrue(array.getBits() <= MAX_BITS);
        }
        for (int i = 0; i < SECTION_SIZE; i++) {
            assertEquals(expected[i], array.get(i));
            assertEquals(Integer.valueOf(expected[i]), array.getObject(i));
        }
    }

    /**
     * Three quarters of the values go unused, {@link PalettizedArray#narrow} keeps each value at the fewest bits.
     */
    @ParameterizedTest
    @MethodSource("valuePools")
    void narrowedArrayKeepsTheValuesAtTheFewestBits(int distinctValues, int maxValue) {
        final int MAX_PALETTE_SIZE = 256;
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] expected = fillFromPool(pool);
        PalettizedArray array = PalettizedArray.copyOf(expected.clone(), Integer::valueOf);
        int[] remainingPool = Arrays.copyOf(pool, Math.max(1, distinctValues / 4));
        for (int i = 0; i < SECTION_SIZE; i++) {
            expected[i] = remainingPool[i % remainingPool.length];
            array = array.set(i, expected[i]);
        }

        PalettizedArray narrowed = array.narrow();

        assertArrayEquals(expected, readValues(narrowed, SECTION_SIZE));
        for (int i = 0; i < SECTION_SIZE; i++) {
            assertEquals(Integer.valueOf(expected[i]), narrowed.getObject(i));
        }
        assertEquals(remainingPool.length <= MAX_PALETTE_SIZE ? remainingPool.length : 0, narrowed.getPaletteSize());
        if (narrowed.getPaletteSize() > 0 && narrowed.getBits() > 0) {
            int narrowerBits = narrowed.getBits() / 2;
            assertTrue(narrowed.getPaletteSize() > 1 << narrowerBits);
        }
        assertSame(narrowed, narrowed.narrow());
        writeRandomValues(random, narrowed, expected, pool);
    }

    /** {@link PalettizedArray#narrow} of a restored array with an entry whose index is past the palette returns it. */
    @Test
    void narrowKeepsIndexPastRestoredPalette() {
        PalettizedArray array = restoreWithIndexPastPalette(1);

        assertSame(array, array.narrow());
    }

    /** An entry of a damaged save whose index is past the palette reads 0 after new values fill the palette. */
    @Test
    void indexPastRestoredPaletteKeepsReadingZero() {
        final int SAVED_VALUE = 5;
        final int NEW_VALUES = 3;
        PalettizedArray array = restoreWithIndexPastPalette(SAVED_VALUE);

        for (int i = 0; i < NEW_VALUES; i++) {
            array = array.set(2 + i, SAVED_VALUE + 1 + i);
        }

        assertEquals(0, array.get(1));
        assertEquals(SAVED_VALUE, array.get(0));
        assertEquals(SAVED_VALUE + NEW_VALUES, array.get(1 + NEW_VALUES));
    }

    /**
     * {@link PalettizedArray#set} of the value of a one-value array returns the array, and set() of another value
     * returns a copy. {@link PalettizedArray#trySetObject} returns true for the object of the value alone. The entries
     * stay 0.
     */
    @Test
    void singleValueArrayNeverChanges() {
        final int MAX_VALUE = 16;
        Random random = new Random(SEED);
        PalettizedArray array = new PalettizedArray(SECTION_SIZE, 0, Integer::valueOf);

        for (int value = 0; value < MAX_VALUE; value++) {
            for (int index : new int[] { 0, SECTION_SIZE - 1, random.nextInt(SECTION_SIZE) }) {
                assertEquals(value == 0, array.set(index, value) == array);
                assertEquals(value == 0, array.trySetObject(index, Integer.valueOf(value)));
            }
        }
        assertArrayEquals(new int[SECTION_SIZE], readValues(array, SECTION_SIZE));
    }

    /** Restores a 2-bit array whose palette has {@code savedValue} alone, and whose entry 1 has index 3. */
    private static PalettizedArray restoreWithIndexPastPalette(int savedValue) {
        final int BITS = 2;
        int[] wordHalves = { 0b1100, 0 };
        return PalettizedArray.restore(SECTION_SIZE, BITS, new int[] { savedValue }, wordHalves, null);
    }

    /** Returns entries that take the values of {@code pool} in turn. */
    private static int[] fillFromPool(int[] pool) {
        int[] values = new int[SECTION_SIZE];
        for (int i = 0; i < SECTION_SIZE; i++) {
            values[i] = pool[i % pool.length];
        }
        return values;
    }

    /**
     * Writes values of {@code pool} to random entries of {@code array} and of {@code expected}. Before each write,
     * the entry of {@code array} has to equal the entry of {@code expected}.
     */
    private static PalettizedArray writeRandomValues(Random random, PalettizedArray array, int[] expected, int[] pool) {
        final int WRITES = 20_000;
        PalettizedArray written = array;
        for (int write = 0; write < WRITES; write++) {
            int index = random.nextInt(SECTION_SIZE);
            int value = pool[random.nextInt(pool.length)];
            assertEquals(expected[index], written.get(index));
            written = written.set(index, value);
            expected[index] = value;
        }
        return written;
    }
}
