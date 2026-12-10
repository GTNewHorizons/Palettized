package com.gtnewhorizons.palettized.section;

import java.util.Arrays;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.params.provider.Arguments;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/** Generates the values and the saved tags of sections for tests. */
public final class TestSections {

    public static final int MAX_BLOCK_ID = 0xFFFFFF;
    public static final int MAX_METADATA = 0xFFFF;

    private TestSections() {}

    /**
     * Returns pools of distinct values at the sizes where the bits change, and past a full palette. Each pool of two or
     * more values has 0 and {@code maxValue}.
     */
    public static Stream<Arguments> valuePools() {
        return Stream.of(1, 2, 3, 4, 5, 16, 17, 256, 257, 1000)
            .flatMap(count -> Stream.of(Arguments.of(count, 0xFFF), Arguments.of(count, MAX_BLOCK_ID)));
    }

    /**
     * Returns the values of a section from a pool of {@code distinctValues} values. The pool has 0 and
     * {@code maxValue}.
     */
    public static int[] generateValues(long seed, int distinctValues, int maxValue) {
        Random random = new Random(seed + Objects.hash(distinctValues, maxValue));
        int[] pool = new int[distinctValues];
        pool[0] = maxValue;
        for (int i = 1; i < distinctValues; i++) {
            pool[i] = i == 1 ? 0 : random.nextInt(maxValue);
        }
        int[] values = new int[PalettizedSection.SIZE];
        for (int i = 0; i < values.length; i++) {
            values[i] = pool[random.nextInt(pool.length)];
        }
        values[0] = pool[0];
        values[1] = pool[pool.length - 1];
        return values;
    }

    /**
     * Returns the ints of a section with generated palettes in each damaged form that {@link PalettizedFormat#readInts}
     * rejects.
     */
    public static Stream<int[]> damagedPalettizedInts() {
        final long SEED = 4;
        int[] valid = PalettizedFormat.writeInts(
            PalettizedArray.copyOf(generateValues(SEED, 17, MAX_BLOCK_ID), null),
            PalettizedArray.copyOf(generateValues(SEED, 3, MAX_METADATA), null));
        int[] otherVersion = valid.clone();
        otherVersion[0] = PalettizedFormat.LAYOUT_VERSION + 1;
        int[] oddBits = valid.clone();
        oddBits[1] = 3;
        return Stream.of(Arrays.copyOf(valid, valid.length - 1), otherVersion, oddBits, new int[0]);
    }

    /** Returns a section tag in EndlessIDs' format. The tag also has a light array that the rewrites don't change. */
    public static NBTTagCompound createEndlessIdsSection(int y, int[] blockIds, int[] metadata) {
        final int LIGHT_BYTES = PalettizedSection.SIZE / 2;
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setByte("Y", (byte) y);
        sectionTag.setByteArray("BlockLight", new byte[LIGHT_BYTES]);
        EndlessIdsFormat.BLOCK_IDS.writeNbt(PalettizedArray.copyOf(blockIds, null), sectionTag);
        EndlessIdsFormat.METADATA.writeNbt(PalettizedArray.copyOf(metadata, null), sectionTag);
        return sectionTag;
    }

    public static int[] readEndlessIdsValues(EndlessIdsFormat format, NBTTagCompound sectionTag) {
        int[] values = new int[PalettizedSection.SIZE];
        format.readNbt(sectionTag, null)
            .copyValues(values);
        return values;
    }
}
