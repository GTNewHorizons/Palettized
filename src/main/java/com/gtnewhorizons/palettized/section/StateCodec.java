package com.gtnewhorizons.palettized.section;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PaletteValueCodec;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/**
 * Maps the values of a section's {@link PalettizedArray} to the block ID and metadata of each state, and back. A save
 * or a packet writes a palette value as the block ID and the metadata.
 */
public interface StateCodec extends PaletteValueCodec {

    int getBlockId(int value);

    int getMetadata(int value);

    int getValue(int blockId, int metadata);

    @Override
    default void writeValue(int value, IntConsumer output) {
        output.accept(getBlockId(value));
        output.accept(getMetadata(value));
    }

    /** @throws IllegalArgumentException if the ints are out of range */
    @Override
    default int readValue(IntSupplier input) {
        int blockId = input.getAsInt();
        int metadata = input.getAsInt();
        boolean validEntry = blockId >= 0 && blockId <= BlockStates.MAX_BLOCK_ID
            && metadata >= 0
            && metadata <= BlockStates.MAX_METADATA;
        if (!validEntry) {
            throw new IllegalArgumentException(
                "Palette value of block ID " + blockId
                    + " and metadata "
                    + metadata
                    + " (expected a block ID up to "
                    + BlockStates.MAX_BLOCK_ID
                    + " and metadata up to "
                    + BlockStates.MAX_METADATA
                    + ")");
        }
        return getValue(blockId, metadata);
    }
}
