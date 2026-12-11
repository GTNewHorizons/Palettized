package com.gtnewhorizons.palettized.section;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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

    /**
     * A saved section reads back the block ID and metadata of each entry. A
     * section has as many states as the pool has values, so the pool of 257 values reaches the 16-bit layout.
     */
    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#valuePools")
    void savedIntsReadBackTheSectionWritten(int distinctValues, int maxValue) {
        int[] blockIds = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadata = TestSections.deriveMetadata(blockIds);
        LocalStates written = new LocalStates();
        PalettizedArray states = PalettizedArray.copyOf(TestSections.encodeStates(written, blockIds, metadata), null);

        LocalStates readStates = new LocalStates();
        PalettizedArray read = PalettizedFormat.readInts(PalettizedFormat.writeInts(states, written), readStates, null);

        assertArrayEquals(blockIds, TestSections.decodeBlockIds(readStates, read));
        assertArrayEquals(metadata, TestSections.decodeMetadata(readStates, read));
    }

    /** Converting a section tag replaces EndlessIDs' block tags with a palette of the same pairs. */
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

        LocalStates readStates = new LocalStates();
        PalettizedArray read = PalettizedFormat
            .readInts(sectionTag.getIntArray(PalettizedFormat.TAG), readStates, null);
        assertArrayEquals(blockIds, TestSections.decodeBlockIds(readStates, read));
        assertArrayEquals(metadata, TestSections.decodeMetadata(readStates, read));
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
    void packetReadsBackTheStatesWritten(int distinctValues, int maxValue, ByteOrder order) {
        int[] blockIds = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadata = TestSections.deriveMetadata(blockIds);
        LocalStates written = new LocalStates();
        PalettizedArray states = PalettizedArray.copyOf(TestSections.encodeStates(written, blockIds, metadata), null);
        ByteBuffer buffer = ByteBuffer.allocate(PalettizedFormat.MAX_SECTION_PACKET_BYTES)
            .order(order);

        PalettizedFormat.writePacketStates(states, written, buffer);
        int position = buffer.position();
        buffer.flip();

        LocalStates readStates = new LocalStates();
        PalettizedArray read = PalettizedFormat.readPacketStates(buffer, readStates, null);
        assertArrayEquals(blockIds, TestSections.decodeBlockIds(readStates, read));
        assertArrayEquals(metadata, TestSections.decodeMetadata(readStates, read));
        assertEquals(position, buffer.position());
    }

    /**
     * The count of a palette index is the number of entries with the index's palette value, in a pass for the index
     * and in one pass for every index. An array whose words store the values themselves has no palette index to count.
     */
    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#valuePools")
    void entriesWithIndexAreTheEntriesOfThatPaletteValue(int distinctValues, int maxValue) {
        int[] values = TestSections.generateValues(SEED, distinctValues, maxValue);
        PalettizedArray array = PalettizedArray.copyOf(values, null);

        int[] palette = array.copyPalette();

        if (palette == null) {
            assertThrows(IllegalStateException.class, () -> array.countEntriesWithIndex(0));
            assertThrows(IllegalStateException.class, () -> array.countEntriesPerIndex(new int[1]));
            return;
        }
        int[] counts = new int[1 << array.getBits()];
        array.countEntriesPerIndex(counts);
        for (int i = 0; i < palette.length; i++) {
            int entries = 0;
            for (int value : values) {
                entries += value == palette[i] ? 1 : 0;
            }
            assertEquals(entries, array.countEntriesWithIndex(i));
            assertEquals(entries, counts[i]);
        }
    }

    /** An index past the palette reads as the state value 0. The game's state value 0 is air. */
    @Test
    void damagedIndicesReadAsStateZero() {
        final int PALETTE_BLOCK_ID = 5;
        final int BITS = 2;
        int[] words = new int[2 * PalettizedArray.countWords(PalettizedSection.SIZE, BITS)];
        // entry 0 has index 0, and entry 1 has index 3, which is past the palette of one entry
        words[0] = 0b1100;
        int[] header = { PalettizedFormat.LAYOUT_VERSION, BITS, 1, PALETTE_BLOCK_ID, 0, 0, 1, PalettizedSection.SIZE };
        int[] ints = Arrays.copyOf(header, header.length + words.length);
        System.arraycopy(words, 0, ints, header.length, words.length);
        LocalStates states = new LocalStates();
        // `BlockStates` gives air the state value 0. The test numbers air first too
        states.getValue(0, 0);

        PalettizedArray read = PalettizedFormat.readInts(ints, states, null);

        int[] blockIds = TestSections.decodeBlockIds(states, read);
        assertEquals(PALETTE_BLOCK_ID, blockIds[0]);
        assertEquals(0, blockIds[1]);
    }

    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#damagedPalettizedInts")
    void rejectsDamagedAndOtherLayouts(int[] damagedInts) {
        assertThrows(
            IllegalArgumentException.class,
            () -> PalettizedFormat.readInts(damagedInts, new LocalStates(), null));
    }
}
