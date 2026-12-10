package com.gtnewhorizons.palettized.palette;

/** Reads the values of a {@link PalettizedArray} for a test to compare. */
public final class TestArrays {

    private TestArrays() {}

    public static int[] readValues(PalettizedArray array, int size) {
        int[] values = new int[size];
        array.copyValues(values);
        return values;
    }
}
