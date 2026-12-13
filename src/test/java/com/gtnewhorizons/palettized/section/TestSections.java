package com.gtnewhorizons.palettized.section;

import java.util.Arrays;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.params.provider.Arguments;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;
import com.gtnewhorizons.palettized.api.TestArrays;

/** Generates the values and the saved tags of sections for tests. */
public final class TestSections {

    public static final int MAX_BLOCK_ID = 0xFFFFFF;
    public static final int MAX_METADATA = 0xFFFF;

    private TestSections() {}

    public static Stream<Arguments> valuePools() {
        final int SMALL_MAX_VALUE = 0xFFF;
        return TestArrays.createValuePools(SMALL_MAX_VALUE, MAX_BLOCK_ID);
    }

    /**
     * Returns the values of a section from the pool of {@link TestArrays#pickDistinct}. Entry 0 has the first value of
     * the pool, and entry 1 the last.
     */
    public static int[] generateValues(long seed, int distinctValues, int maxValue) {
        Random random = new Random(seed + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] values = new int[PalettizedSection.SIZE];
        for (int i = 0; i < values.length; i++) {
            values[i] = pool[random.nextInt(pool.length)];
        }
        values[0] = pool[0];
        values[1] = pool[pool.length - 1];
        return values;
    }

    /** Returns metadata for each block ID, so a section has as many states as distinct block IDs. */
    public static int[] deriveMetadata(int[] blockIds) {
        int[] metadata = new int[blockIds.length];
        for (int i = 0; i < blockIds.length; i++) {
            metadata[i] = blockIds[i] & MAX_METADATA;
        }
        return metadata;
    }

    /** Returns the state value that {@code states} gives each pair of block ID and metadata. */
    public static int[] encodeStates(StateCodec states, int[] blockIds, int[] metadata) {
        int[] values = new int[blockIds.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getValue(blockIds[i], metadata[i]);
        }
        return values;
    }

    public static int[] decodeBlockIds(StateCodec states, PalettizedArray<?> array) {
        int[] values = new int[PalettizedSection.SIZE];
        array.copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getBlockId(values[i]);
        }
        return values;
    }

    public static int[] decodeMetadata(StateCodec states, PalettizedArray<?> array) {
        int[] values = new int[PalettizedSection.SIZE];
        array.copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getMetadata(values[i]);
        }
        return values;
    }

    /**
     * Returns the ints of a section whose palette has one entry, of block ID {@code paletteBlockId}. Entry 1 has index
     * 3, and index 3 is past the palette. The other entries have index 0.
     */
    public static int[] createDamagedIndexInts(int paletteBlockId) {
        final int BITS = 2;
        int[] words = new int[PalettizedSection.SIZE * BITS / Integer.SIZE];
        words[0] = 0b1100;
        int[] header = { PalettizedArrayCodec.LAYOUT_VERSION, PalettizedSection.SIZE, BITS, 1, paletteBlockId, 0, 0 };
        int[] ints = Arrays.copyOf(header, header.length + words.length);
        System.arraycopy(words, 0, ints, header.length, words.length);
        return ints;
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
        format.readNbt(sectionTag)
            .copyValues(values);
        return values;
    }
}
