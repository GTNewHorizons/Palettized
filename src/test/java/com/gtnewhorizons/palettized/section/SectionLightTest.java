package com.gtnewhorizons.palettized.section;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import java.util.stream.IntStream;

import net.minecraft.world.chunk.NibbleArray;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Checks that {@link SectionLight} finds the value of a light layer of one value, and only of such a layer. */
class SectionLightTest {

    private static final long SEED = 1;

    static IntStream lightValues() {
        final int VALUES = 16;
        return IntStream.range(0, VALUES);
    }

    /**
     * A layer that {@link SectionLight#expand} fills reads as its value. A layer with one other entry doesn't: the low
     * and the high nibble of the first byte, the last entry, and a random entry. Writing into an expanded layer leaves
     * the next expanded layer of the value whole.
     */
    @ParameterizedTest
    @MethodSource("lightValues")
    void onlyALayerOfOneValueIsFound(int value) {
        int[] changedIndices = { 0, 1, PalettizedSection.SIZE - 1,
            new Random(SEED + value).nextInt(PalettizedSection.SIZE) };

        assertEquals(value, SectionLight.findSingleValue(SectionLight.expand(value).data));
        for (int index : changedIndices) {
            NibbleArray layer = SectionLight.expand(value);
            layer.set(index & 15, index >> 8, index >> 4 & 15, value ^ 1);
            assertEquals(-1, SectionLight.findSingleValue(layer.data), "entry " + index);
        }
        assertEquals(value, SectionLight.findSingleValue(SectionLight.expand(value).data));
    }
}
