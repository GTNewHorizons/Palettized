package com.gtnewhorizons.palettized.section;

import static com.gtnewhorizons.palettized.api.TestArrays.readValues;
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

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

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

    /** Returns each maximum value in each {@link Form}. */
    static Stream<Arguments> roundTripCases() {
        return maxValues().flatMap(
            maxValue -> Stream.of(Form.values())
                .map(form -> Arguments.of(maxValue.get()[0], maxValue.get()[1], form)));
    }

    @ParameterizedTest
    @MethodSource("roundTripCases")
    void readBackHasTheValuesWritten(EndlessIdsFormat format, int maxValue, Form form) {
        int[] values = generateValues(format, maxValue);

        PalettizedArray<?> read = form.writeAndRead(format, PalettizedArray.copyOf(values, null));

        assertArrayEquals(values, readValues(read, PalettizedSection.SIZE));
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
            EndlessIdsFormat.BLOCK_IDS.readNbt(sectionTag)
                .get(INDEX));
        assertEquals(
            0x789A,
            EndlessIdsFormat.METADATA.readNbt(sectionTag)
                .get(INDEX));
        assertEquals(
            0,
            EndlessIdsFormat.BLOCK_IDS.readNbt(sectionTag)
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

    /** The forms that {@link EndlessIdsFormat} writes: section NBT and a packet. */
    enum Form {

        NBT {

            @Override
            PalettizedArray<?> writeAndRead(EndlessIdsFormat format, PalettizedArray<?> array) {
                NBTTagCompound sectionTag = new NBTTagCompound();
                format.writeNbt(array, sectionTag);
                return format.readNbt(sectionTag);
            }
        },
        PACKET {

            /** Returns the array read back from a packet, and checks that the read ends where the write ended. */
            @Override
            PalettizedArray<?> writeAndRead(EndlessIdsFormat format, PalettizedArray<?> array) {
                final int BUFFER_BYTES = 4 * PalettizedSection.SIZE;
                ByteBuffer buffer = ByteBuffer.allocate(BUFFER_BYTES);
                int flag = format.writePacket(array, buffer);
                int written = buffer.position();
                buffer.flip();
                PalettizedArray<?> read = format.readPacket(buffer, flag);
                assertEquals(written, buffer.position());
                return read;
            }
        };

        abstract PalettizedArray<?> writeAndRead(EndlessIdsFormat format, PalettizedArray<?> array);
    }
}
