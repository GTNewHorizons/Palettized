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

    public static int[] decodeBlockIds(StateCodec states, PalettizedArray array) {
        int[] values = new int[PalettizedSection.SIZE];
        array.copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getBlockId(values[i]);
        }
        return values;
    }

    public static int[] decodeMetadata(StateCodec states, PalettizedArray array) {
        int[] values = new int[PalettizedSection.SIZE];
        array.copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getMetadata(values[i]);
        }
        return values;
    }

    /**
     * Returns the ints of a section with a generated palette in each damaged form that
     * {@link PalettizedFormat#readInts} rejects.
     */
    public static Stream<int[]> damagedPalettizedInts() {
        final long SEED = 4;
        final int FIRST_STORED_COUNT = 5;
        int[] blockIds = generateValues(SEED, 17, MAX_BLOCK_ID);
        LocalStates states = new LocalStates();
        int[] valid = PalettizedFormat
            .writeInts(PalettizedArray.copyOf(encodeStates(states, blockIds, deriveMetadata(blockIds)), null), states);
        int[] otherVersion = valid.clone();
        otherVersion[0] = PalettizedFormat.LAYOUT_VERSION + 1;
        int[] oddBits = valid.clone();
        oddBits[1] = 3;
        int[] emptyPalette = valid.clone();
        emptyPalette[2] = 0;
        int[] storedProperties = valid.clone();
        storedProperties[FIRST_STORED_COUNT] = 1;
        return Stream.of(
            Arrays.copyOf(valid, valid.length - 1),
            otherVersion,
            oddBits,
            emptyPalette,
            storedProperties,
            new int[0]);
    }

    /**
     * Returns the ints of a section whose palette has one entry, of block ID {@code paletteBlockId}. Entry 1 has index
     * 3, and index 3 is past the palette. The other entries have index 0.
     */
    public static int[] createDamagedIndexInts(int paletteBlockId) {
        final int BITS = 2;
        int[] words = new int[2 * PalettizedArray.countWords(PalettizedSection.SIZE, BITS)];
        words[0] = 0b1100;
        int[] header = { PalettizedFormat.LAYOUT_VERSION, BITS, 1, paletteBlockId, 0, 0, 1, PalettizedSection.SIZE };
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
