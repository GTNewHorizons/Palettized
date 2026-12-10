package com.gtnewhorizons.palettized.section;

import static com.gtnewhorizons.palettized.palette.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.stream.Stream;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/** Checks that {@link PalettizedFormat} reads back what it writes, and reads damaged input as air or rejects it. */
class PalettizedFormatTest {

    private static final long SEED = 1;

    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#valuePools")
    void savedIntsReadBackTheSectionWritten(int distinctValues, int maxValue) {
        int[] blockIdValues = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadataValues = TestSections.generateValues(SEED, distinctValues, TestSections.MAX_METADATA);
        PalettizedArray blockIds = PalettizedArray.copyOf(blockIdValues, null);

        PalettizedFormat.SectionPalettes read = PalettizedFormat
            .readInts(PalettizedFormat.writeInts(blockIds, PalettizedArray.copyOf(metadataValues, null)), null);

        assertArrayEquals(blockIdValues, readValues(read.blockIds, PalettizedSection.SIZE));
        assertArrayEquals(metadataValues, readValues(read.metadata, PalettizedSection.SIZE));
        assertArrayEquals(blockIds.countPaletteValues(), read.counts);
    }

    /** Converting a section tag replaces EndlessIDs' block tags with palettes of the same values. */
    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#valuePools")
    void conversionKeepsTheBlocksAndTheOtherTags(int distinctValues, int maxValue) {
        final int SECTION_Y = 3;
        int[] blockIds = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadata = TestSections.generateValues(SEED, distinctValues, TestSections.MAX_METADATA);
        NBTTagCompound sectionTag = TestSections.createEndlessIdsSection(SECTION_Y, blockIds, metadata);
        byte[] light = sectionTag.getByteArray("BlockLight")
            .clone();

        PalettizedFormat.convertEndlessIdsNbt(sectionTag);

        PalettizedFormat.SectionPalettes read = PalettizedFormat
            .readInts(sectionTag.getIntArray(PalettizedFormat.TAG), null);
        assertArrayEquals(blockIds, readValues(read.blockIds, PalettizedSection.SIZE));
        assertArrayEquals(metadata, readValues(read.metadata, PalettizedSection.SIZE));
        int[] air = new int[PalettizedSection.SIZE];
        assertArrayEquals(air, TestSections.readEndlessIdsValues(EndlessIdsFormat.BLOCK_IDS, sectionTag));
        assertArrayEquals(air, TestSections.readEndlessIdsValues(EndlessIdsFormat.METADATA, sectionTag));
        assertEquals(SECTION_Y, sectionTag.getByte("Y"));
        assertArrayEquals(light, sectionTag.getByteArray("BlockLight"));
    }

    /**
     * Returns each value pool once in each byte order. {@link PalettizedArray#putWordHalves} writes in the byte order
     * of the buffer.
     */
    static Stream<Arguments> packetCases() {
        return TestSections.valuePools()
            .flatMap(
                pool -> Stream.of(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)
                    .map(order -> Arguments.of(pool.get()[0], pool.get()[1], order)));
    }

    @ParameterizedTest
    @MethodSource("packetCases")
    void packetReadsBackTheValuesWritten(int distinctValues, int maxValue, ByteOrder order) {
        int[] values = TestSections.generateValues(SEED, distinctValues, maxValue);
        ByteBuffer buffer = ByteBuffer.allocate(PalettizedFormat.MAX_SECTION_PACKET_BYTES)
            .order(order);

        PalettizedFormat.writePacketArray(PalettizedArray.copyOf(values, null), buffer);
        int written = buffer.position();
        buffer.flip();

        assertArrayEquals(values, readValues(PalettizedFormat.readPacketArray(buffer, null), PalettizedSection.SIZE));
        assertEquals(written, buffer.position());
    }

    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#valuePools")
    void paletteCountsAreTheEntriesOfEachValue(int distinctValues, int maxValue) {
        int[] values = TestSections.generateValues(SEED, distinctValues, maxValue);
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

    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#damagedPalettizedInts")
    void rejectsDamagedAndOtherLayouts(int[] damagedInts) {
        assertThrows(IllegalArgumentException.class, () -> PalettizedFormat.readInts(damagedInts, null));
    }
}
