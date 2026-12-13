package com.gtnewhorizons.palettized.section;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PaletteValueCodec;
import com.gtnewhorizons.palettized.state.BlockStates;

/**
 * Maps the values of a state array to the block ID and metadata of each state, and back. A save or a packet writes a
 * palette value as the block ID, the metadata and the number of stored properties. The number is 0 in this layout.
 */
public interface StateCodec extends PaletteValueCodec {

    int getBlockId(int value);

    int getMetadata(int value);

    int getValue(int blockId, int metadata);

    @Override
    default void writeValue(int value, IntConsumer output) {
        output.accept(getBlockId(value));
        output.accept(getMetadata(value));
        output.accept(0);
    }

    /** @throws IllegalArgumentException if the ints are out of range or have stored properties */
    @Override
    default int readValue(IntSupplier input) {
        int blockId = input.getAsInt();
        int metadata = input.getAsInt();
        int storedCount = input.getAsInt();
        boolean validEntry = blockId >= 0 && blockId <= BlockStates.MAX_BLOCK_ID
            && metadata >= 0
            && metadata <= BlockStates.MAX_METADATA
            && storedCount == 0;
        if (!validEntry) {
            throw new IllegalArgumentException(
                "Palette value of block ID " + blockId
                    + ", metadata "
                    + metadata
                    + " and "
                    + storedCount
                    + " stored properties (expected a block ID up to "
                    + BlockStates.MAX_BLOCK_ID
                    + ", metadata up to "
                    + BlockStates.MAX_METADATA
                    + " and 0 stored properties)");
        }
        return getValue(blockId, metadata);
    }
}
