package com.gtnewhorizons.palettized.section;

import static com.gtnewhorizons.palettized.palette.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/** Checks that {@link EndlessIdsFormat} reads back what it writes, and reads EndlessIDs' layout. */
class EndlessIdsFormatTest {

    private static final long SEED = 1;

    /** Returns each format with a maximum value at each layer boundary and at the top of the format. */
    static Stream<Arguments> maxValues() {
        return Stream.of(
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0xFF),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0x100),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0xFFF),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0x1000),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0xFFFF),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0x10000),
            Arguments.of(EndlessIdsFormat.BLOCK_IDS, 0xFFFFFF),
            Arguments.of(EndlessIdsFormat.METADATA, 0),
            Arguments.of(EndlessIdsFormat.METADATA, 0xF),
            Arguments.of(EndlessIdsFormat.METADATA, 0x10),
            Arguments.of(EndlessIdsFormat.METADATA, 0xFF),
            Arguments.of(EndlessIdsFormat.METADATA, 0x100),
            Arguments.of(EndlessIdsFormat.METADATA, 0xFFFF));
    }

    @ParameterizedTest
    @MethodSource("maxValues")
    void nbtReadsBackTheValuesWritten(EndlessIdsFormat format, int maxValue) {
        int[] values = generateValues(format, maxValue);
        NBTTagCompound sectionTag = new NBTTagCompound();

        format.writeNbt(PalettizedArray.copyOf(values, null), sectionTag);

        assertArrayEquals(values, readValues(format.readNbt(sectionTag, null), PalettizedSection.SIZE));
    }

    @ParameterizedTest
    @MethodSource("maxValues")
    void packetReadsBackTheValuesWritten(EndlessIdsFormat format, int maxValue) {
        final int BUFFER_BYTES = 4 * PalettizedSection.SIZE;
        int[] values = generateValues(format, maxValue);
        ByteBuffer buffer = ByteBuffer.allocate(BUFFER_BYTES);

        int flag = format.writePacket(PalettizedArray.copyOf(values, null), buffer);
        int written = buffer.position();
        buffer.flip();

        assertArrayEquals(values, readValues(format.readPacket(buffer, flag, null), PalettizedSection.SIZE));
        assertEquals(written, buffer.position());
    }

    /** Reads one block in the layout of EndlessIDs, with a block ID of 0x123456 and metadata 0x789A at index 1. */
    @Test
    void readsTheLayoutOfEndlessIds() {
        final int INDEX = 1;
        NBTTagCompound sectionTag = new NBTTagCompound();
        byte[] blocks = new byte[PalettizedSection.SIZE];
        byte[] add = new byte[PalettizedSection.SIZE / 2];
        byte[] blocksB2Hi = new byte[PalettizedSection.SIZE / 2];
        byte[] blocksB3 = new byte[PalettizedSection.SIZE];
        byte[] data = new byte[PalettizedSection.SIZE / 2];
        byte[] data1High = new byte[PalettizedSection.SIZE / 2];
        byte[] data2 = new byte[PalettizedSection.SIZE];
        // an odd index is in the high half of its byte in a nibble array
        blocks[INDEX] = 0x56;
        add[INDEX >> 1] = 0x40;
        blocksB2Hi[INDEX >> 1] = 0x30;
        blocksB3[INDEX] = 0x12;
        data[INDEX >> 1] = (byte) 0xA0;
        data1High[INDEX >> 1] = (byte) 0x90;
        data2[INDEX] = 0x78;
        sectionTag.setByteArray("Blocks", blocks);
        sectionTag.setByteArray("Add", add);
        sectionTag.setByteArray("BlocksB2Hi", blocksB2Hi);
        sectionTag.setByteArray("BlocksB3", blocksB3);
        sectionTag.setByteArray("Data", data);
        sectionTag.setByteArray("Data1High", data1High);
        sectionTag.setByteArray("Data2", data2);

        assertEquals(
            0x123456,
            EndlessIdsFormat.BLOCK_IDS.readNbt(sectionTag, null)
                .get(INDEX));
        assertEquals(
            0x789A,
            EndlessIdsFormat.METADATA.readNbt(sectionTag, null)
                .get(INDEX));
        assertEquals(
            0,
            EndlessIdsFormat.BLOCK_IDS.readNbt(sectionTag, null)
                .get(0));
    }

    private static int[] generateValues(EndlessIdsFormat format, int maxValue) {
        Random random = new Random(SEED + Objects.hash(format.name(), maxValue));
        int[] values = new int[PalettizedSection.SIZE];
        for (int i = 0; i < values.length; i++) {
            values[i] = random.nextInt(maxValue + 1);
        }
        values[random.nextInt(values.length)] = maxValue;
        return values;
    }
}
