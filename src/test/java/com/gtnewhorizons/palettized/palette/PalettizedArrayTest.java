package com.gtnewhorizons.palettized.palette;

import static com.gtnewhorizons.palettized.palette.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Checks {@link PalettizedArray} against a plain int array over random writes. */
class PalettizedArrayTest {

    private static final int SECTION_SIZE = 4096;
    private static final long SEED = 1;

    /**
     * Returns pools of distinct values at the sizes where the layout changes:
     * <ul>
     * <li>one value</li>
     * <li>a full palette of 1, 4, and 8 bits</li>
     * <li>one value past each full palette</li>
     * <li>a pool that needs the words to store the values themselves</li>
     * </ul>
     * Each pool of two or more values has 0 and {@code maxValue}.
     */
    static Stream<Arguments> valuePools() {
        final int SMALL_MAX_VALUE = 1 << 12;
        return Stream.of(1, 2, 3, 16, 17, 256, 257, 1000)
            .flatMap(count -> Stream.of(Arguments.of(count, SMALL_MAX_VALUE), Arguments.of(count, Integer.MAX_VALUE)));
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void getReturnsTheLastValueSet(int distinctValues, int maxValue) {
        final int WRITES = 20_000;
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = pickDistinct(random, distinctValues, maxValue);
        int[] expected = new int[SECTION_SIZE];
        Arrays.fill(expected, pool[0]);
        PalettizedArray array = new PalettizedArray(SECTION_SIZE, pool[0], Integer::valueOf);

        for (int write = 0; write < WRITES; write++) {
            int index = random.nextInt(SECTION_SIZE);
            int value = pool[random.nextInt(pool.length)];
            assertEquals(expected[index], array.get(index));
            array = array.set(index, value);
            expected[index] = value;
        }
        for (int i = 0; i < SECTION_SIZE; i++) {
            assertEquals(expected[i], array.get(i));
            assertEquals(Integer.valueOf(expected[i]), array.getObject(i));
        }
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void arrayBuiltFromValuesReturnsThemAndTakesWrites(int distinctValues, int maxValue) {
        final int WRITES = 20_000;
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
        int[] pool = pickDistinct(random, distinctValues, maxValue);
        int[] expected = new int[SECTION_SIZE];
        for (int i = 0; i < SECTION_SIZE; i++) {
            expected[i] = pool[i % pool.length];
        }
        PalettizedArray array = PalettizedArray.copyOf(expected.clone(), Integer::valueOf);

        assertArrayEquals(expected, readValues(array, SECTION_SIZE));
        for (int write = 0; write < WRITES; write++) {
            int index = random.nextInt(SECTION_SIZE);
            int value = pool[random.nextInt(pool.length)];
            assertEquals(expected[index], array.get(index));
            array = array.set(index, value);
            expected[index] = value;
        }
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
        int[] pool = pickDistinct(random, distinctValues, maxValue);
        int[] expected = new int[SECTION_SIZE];
        for (int i = 0; i < SECTION_SIZE; i++) {
            expected[i] = pool[i % pool.length];
        }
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

    @Test
    void unusedValuesDoNotGrowThePalette() throws ReflectiveOperationException {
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
            assertTrue(readBits(array) <= MAX_BITS);
        }
        for (int i = 0; i < SECTION_SIZE; i++) {
            assertEquals(expected[i], array.get(i));
            assertEquals(Integer.valueOf(expected[i]), array.getObject(i));
        }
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

    private static int[] pickDistinct(Random random, int count, int maxValue) {
        Set<Integer> values = new LinkedHashSet<>();
        values.add(maxValue);
        values.add(0);
        while (values.size() < count) {
            values.add(random.nextInt(maxValue));
        }
        return values.stream()
            .limit(count)
            .mapToInt(Integer::intValue)
            .toArray();
    }

    private static int readBits(PalettizedArray array) throws ReflectiveOperationException {
        Field bitsField = PalettizedArray.class.getDeclaredField("bits");
        bitsField.setAccessible(true);
        return bitsField.getInt(array);
    }
}
