package com.armisael.palettized.api;

import java.util.LinkedHashSet;
import java.util.Random;
import java.util.Set;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/** Picks the distinct values of section tests, and reads a {@link PalettizedArray} for a test to compare. */
public final class TestArrays {

    private TestArrays() {}

    /** Returns {@code count} distinct values: {@code maxValue}, then 0, then random values below {@code maxValue}. */
    public static int[] pickDistinct(Random random, int count, int maxValue) {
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

    public static int[] readValues(PalettizedArray<?> array, int size) {
        int[] values = new int[size];
        array.copyValues(values);
        return values;
    }
}
