package com.gtnewhorizons.palettized.height;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.util.Random;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks {@link ColumnHeights}. */
class ColumnHeightsTest {

    private static final long SEED = 1;

    /** A column of one height has a relief of 0, and a tall world has negative heights. */
    @ParameterizedTest
    @ValueSource(ints = { 0, 12, 100_000 })
    void readBackHasTheHeightsWritten(int relief) {
        final int LOWEST = -30_000_000;
        int[] heights = generateHeights(LOWEST, relief);
        NBTTagCompound levelTag = new NBTTagCompound();

        ColumnHeights.writeNbt(heights, levelTag);

        assertArrayEquals(heights, ColumnHeights.readNbt(levelTag));
    }

    @Test
    void readsTheHeightMapOfVanillaAndAChunkWithoutOne() {
        final int SEA_LEVEL = 64;
        final int RELIEF = 12;
        int[] heights = generateHeights(SEA_LEVEL, RELIEF);
        NBTTagCompound vanillaTag = new NBTTagCompound();
        vanillaTag.setIntArray("HeightMap", heights);

        assertArrayEquals(heights, ColumnHeights.readNbt(vanillaTag));
        assertArrayEquals(new int[ColumnHeights.SIZE], ColumnHeights.readNbt(new NBTTagCompound()));
    }

    private static int[] generateHeights(int lowest, int relief) {
        Random random = new Random(SEED);
        int[] heights = new int[ColumnHeights.SIZE];
        for (int i = 0; i < heights.length; i++) {
            heights[i] = lowest + random.nextInt(relief + 1);
        }
        return heights;
    }
}
