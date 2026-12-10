package com.gtnewhorizons.palettized.section;

import static com.gtnewhorizons.palettized.palette.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/** Checks that {@link PalettizedFormat} reads back what it writes, and reads damaged input as air or rejects it. */
class PalettizedFormatTest {

    private static final long SEED = 1;

    /**
     * Returns pools of distinct values at the sizes where the bits change, and past a full palette. Each pool of two or
     * more values has 0 and {@code maxValue}.
     */
    static Stream<Arguments> valuePools() {
        final int BLOCK_ID_MAX = 0xFFFFFF;
        return Stream.of(1, 2, 3, 4, 5, 16, 17, 256, 257, 1000)
            .flatMap(count -> Stream.of(Arguments.of(count, 0xFFF), Arguments.of(count, BLOCK_ID_MAX)));
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void savedIntsReadBackTheSectionWritten(int distinctValues, int maxValue) {
        final int MAX_METADATA = 0xFFFF;
        int[] blockIdValues = generateValues(distinctValues, maxValue);
        int[] metadataValues = generateValues(distinctValues, MAX_METADATA);
        PalettizedArray blockIds = PalettizedArray.copyOf(blockIdValues, null);

        PalettizedFormat.SectionPalettes read = PalettizedFormat
            .readInts(PalettizedFormat.writeInts(blockIds, PalettizedArray.copyOf(metadataValues, null)), null);

        assertArrayEquals(blockIdValues, readValues(read.blockIds, PalettizedSection.SIZE));
        assertArrayEquals(metadataValues, readValues(read.metadata, PalettizedSection.SIZE));
        assertArrayEquals(blockIds.countPaletteValues(), read.counts);
    }

    /**
     * Returns each value pool once in each byte order. {@link PalettizedArray#putWordHalves} writes in the byte order
     * of the buffer.
     */
    static Stream<Arguments> packetCases() {
        return valuePools().flatMap(
            pool -> Stream.of(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)
                .map(order -> Arguments.of(pool.get()[0], pool.get()[1], order)));
    }

    @ParameterizedTest
    @MethodSource("packetCases")
    void packetReadsBackTheValuesWritten(int distinctValues, int maxValue, ByteOrder order) {
        int[] values = generateValues(distinctValues, maxValue);
        ByteBuffer buffer = ByteBuffer.allocate(PalettizedFormat.MAX_SECTION_PACKET_BYTES)
            .order(order);

        PalettizedFormat.writePacketArray(PalettizedArray.copyOf(values, null), buffer);
        int written = buffer.position();
        buffer.flip();

        assertArrayEquals(values, readValues(PalettizedFormat.readPacketArray(buffer, null), PalettizedSection.SIZE));
        assertEquals(written, buffer.position());
    }

    @ParameterizedTest
    @MethodSource("valuePools")
    void paletteCountsAreTheEntriesOfEachValue(int distinctValues, int maxValue) {
        int[] values = generateValues(distinctValues, maxValue);
        PalettizedArray array = PalettizedArray.copyOf(values, null);

        int[] palette = array.copyPalette();
        int[] counts = array.countPaletteValues();

        if (palette == null) {
            assertNull(counts);
            return;
        }
        for (int i = 0; i < palette.length; i++) {
            int entries = 0;
            for (int value : values) {
                entries += value == palette[i] ? 1 : 0;
            }
            assertEquals(entries, counts[i]);
        }
    }

    /** An index past the palette reads as 0. */
    @Test
    void damagedIndicesReadAsZero() {
        final int PALETTE_VALUE = 5;
        final int BITS = 2;
        int[] words = new int[2 * PalettizedArray.countWords(PalettizedSection.SIZE, BITS)];
        // entry 0 has index 0, and entry 1 has index 3, which is past the palette of one value
        words[0] = 0b1100;
        int[] header = { PalettizedFormat.LAYOUT_VERSION, BITS, 1, PALETTE_VALUE, 1, PalettizedSection.SIZE, 0, 1, 0 };
        int[] ints = Arrays.copyOf(header, header.length + words.length);
        System.arraycopy(words, 0, ints, header.length, words.length);

        PalettizedArray blockIds = PalettizedFormat.readInts(ints, null).blockIds;

        assertEquals(PALETTE_VALUE, blockIds.get(0));
        assertEquals(0, blockIds.get(1));
    }

    @Test
    void rejectsDamagedAndOtherLayouts() {
        int[] valid = PalettizedFormat.writeInts(
            PalettizedArray.copyOf(generateValues(3, 0xFFF), null),
            PalettizedArray.copyOf(generateValues(1, 0), null));
        int[] truncated = Arrays.copyOf(valid, valid.length - 1);
        int[] otherVersion = valid.clone();
        otherVersion[0] = PalettizedFormat.LAYOUT_VERSION + 1;
        int[] oddBits = valid.clone();
        oddBits[1] = 3;

        assertThrows(IllegalArgumentException.class, () -> PalettizedFormat.readInts(truncated, null));
        assertThrows(IllegalArgumentException.class, () -> PalettizedFormat.readInts(otherVersion, null));
        assertThrows(IllegalArgumentException.class, () -> PalettizedFormat.readInts(oddBits, null));
        assertThrows(IllegalArgumentException.class, () -> PalettizedFormat.readInts(new int[0], null));
    }

    private static int[] generateValues(int distinctValues, int maxValue) {
        Random random = new Random(SEED + Objects.hash(distinctValues, maxValue));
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
}
