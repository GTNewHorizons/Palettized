package com.gtnewhorizons.palettized.section;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.stream.Stream;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;
import com.gtnewhorizons.palettized.api.PalettizedSections;

/**
 * Checks that {@link PalettizedFormat} and {@link StateCodec} as the value codec read back the block ID and
 * metadata of each entry, and reject a palette value with stored properties.
 */
class PalettizedFormatTest {

    private static final long SEED = 1;

    /** Returns each value pool in each {@link Form}. */
    static Stream<Arguments> roundTripCases() {
        return TestSections.valuePools()
            .flatMap(
                pool -> Stream.of(Form.values())
                    .map(form -> Arguments.of(pool.get()[0], pool.get()[1], form)));
    }

    /** A section has as many states as the pool has values, so the pool of 257 values reaches 16-bit indices. */
    @ParameterizedTest
    @MethodSource("roundTripCases")
    void readBackHasTheBlocksWritten(int distinctValues, int maxValue, Form form) {
        int[] blockIds = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadata = TestSections.deriveMetadata(blockIds);
        LocalStates written = new LocalStates();
        PalettizedArray<?> states = PalettizedArray
            .copyOf(TestSections.encodeStates(written, blockIds, metadata), null);

        LocalStates readStates = new LocalStates();
        PalettizedArray<?> read = form.writeAndRead(states, written, readStates);

        assertArrayEquals(blockIds, TestSections.decodeBlockIds(readStates, read));
        assertArrayEquals(metadata, TestSections.decodeMetadata(readStates, read));
    }

    /**
     * Converting a section tag replaces EndlessIDs' block tags with a palette of the same pairs, and
     * {@link PalettizedSections#readBlockIds} and {@link PalettizedSections#readMetadata} read back the pairs. The
     * section has more than 256 pairs, so the palette takes 16-bit indices. {@link #readBackHasTheBlocksWritten} covers
     * the other widths.
     */
    @Test
    void conversionKeepsTheBlocksAndTheOtherTags() throws IOException {
        final int SECTION_Y = 3;
        final int DISTINCT_VALUES = 1000;
        int[] blockIds = TestSections.generateValues(SEED, DISTINCT_VALUES, TestSections.MAX_BLOCK_ID);
        int[] metadata = TestSections.generateValues(SEED, DISTINCT_VALUES, TestSections.MAX_METADATA);
        NBTTagCompound sectionTag = TestSections.createEndlessIdsSection(SECTION_Y, blockIds, metadata);
        byte[] light = sectionTag.getByteArray("BlockLight")
            .clone();

        PalettizedFormat.convertEndlessIdsNbt(sectionTag);

        LocalStates readStates = new LocalStates();
        PalettizedArray<?> read = PalettizedArrayCodec
            .readInts(sectionTag.getIntArray(PalettizedFormat.TAG), PalettizedSection.SIZE, readStates, null);
        assertArrayEquals(blockIds, TestSections.decodeBlockIds(readStates, read));
        assertArrayEquals(metadata, TestSections.decodeMetadata(readStates, read));
        assertArrayEquals(blockIds, PalettizedSections.readBlockIds(sectionTag));
        assertArrayEquals(metadata, PalettizedSections.readMetadata(sectionTag));
        int[] air = new int[PalettizedSection.SIZE];
        assertArrayEquals(air, TestSections.readEndlessIdsValues(EndlessIdsFormat.BLOCK_IDS, sectionTag));
        assertArrayEquals(air, TestSections.readEndlessIdsValues(EndlessIdsFormat.METADATA, sectionTag));
        assertEquals(SECTION_Y, sectionTag.getByte("Y"));
        assertArrayEquals(light, sectionTag.getByteArray("BlockLight"));
    }

    @Test
    void readRejectsAValueWithStoredProperties() {
        final int FIRST_STORED_COUNT_INDEX = 5;
        int[] blockIds = TestSections.generateValues(SEED, 17, TestSections.MAX_BLOCK_ID);
        LocalStates states = new LocalStates();
        int[] ints = PalettizedArrayCodec.writeInts(
            PalettizedArray
                .copyOf(TestSections.encodeStates(states, blockIds, TestSections.deriveMetadata(blockIds)), null),
            states);
        ints[FIRST_STORED_COUNT_INDEX] = 1;

        assertThrows(
            IllegalArgumentException.class,
            () -> PalettizedArrayCodec.readInts(ints, PalettizedSection.SIZE, new LocalStates(), null));
    }

    /** The forms that {@link PalettizedFormat} writes a section in: NBT ints and a packet. */
    enum Form {

        INTS {

            @Override
            PalettizedArray<?> writeAndRead(PalettizedArray<?> states, LocalStates written, LocalStates readStates) {
                int[] ints = PalettizedArrayCodec.writeInts(states, written);
                return PalettizedArrayCodec.readInts(ints, PalettizedSection.SIZE, readStates, null);
            }
        },
        PACKET {

            /**
             * The buffer has {@link PalettizedFormat#MAX_SECTION_PACKET_BYTES}, so a larger packet overflows it and
             * fails the test.
             */
            @Override
            PalettizedArray<?> writeAndRead(PalettizedArray<?> states, LocalStates written, LocalStates readStates) {
                ByteBuffer buffer = ByteBuffer.allocate(PalettizedFormat.MAX_SECTION_PACKET_BYTES);
                PalettizedArrayCodec.writePacket(states, written, buffer);
                buffer.flip();
                return PalettizedArrayCodec.readPacket(buffer, PalettizedSection.SIZE, readStates, null);
            }
        };

        abstract PalettizedArray<?> writeAndRead(PalettizedArray<?> states, LocalStates written,
            LocalStates readStates);
    }
}
