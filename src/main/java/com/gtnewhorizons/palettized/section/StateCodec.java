package com.gtnewhorizons.palettized.section;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import javax.annotation.Nullable;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PaletteValueCodec;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.state.SavedValueNumbers;
import com.gtnewhorizons.palettized.state.StateStorage;

/**
 * Maps the values of a section's {@link PalettizedArray} to the block ID, metadata, and saved values of each state, and
 * back. A save writes a state without saved properties as the block ID and the metadata. The saved values of other
 * states follow as the world numbers of {@link SavedValueNumbers}:
 *
 * <pre>
 *     block ID, metadata
 *     block ID, metadata | SAVED_VALUES, count, number, number, ...
 * </pre>
 */
public interface StateCodec extends PaletteValueCodec {

    /** The bit of the metadata int that marks saved values after the metadata. */
    int SAVED_VALUES = BlockStates.MAX_METADATA + 1;
    int MAX_SAVED_VALUES = 1024;
    int[] NO_SAVED_NUMBERS = {};

    int getBlockId(int value);

    int getMetadata(int value);

    /** Returns the world numbers of the saved values, or null for a state without saved properties. */
    @Nullable
    int[] getSavedNumbers(int value);

    int getValue(int blockId, int metadata, int[] savedNumbers);

    @Override
    default void writeValue(int value, IntConsumer output) {
        int[] savedNumbers = getSavedNumbers(value);
        output.accept(getBlockId(value));
        if (savedNumbers == null) {
            output.accept(getMetadata(value));
            return;
        }
        output.accept(getMetadata(value) | SAVED_VALUES);
        output.accept(savedNumbers.length);
        for (int number : savedNumbers) {
            output.accept(number);
        }
    }

    /** @throws IllegalArgumentException if the ints are out of range */
    @Override
    default int readValue(IntSupplier input) {
        int blockId = input.getAsInt();
        int rawMetadata = input.getAsInt();
        int metadata = rawMetadata & ~SAVED_VALUES;
        checkEntry(blockId, metadata);
        if ((rawMetadata & SAVED_VALUES) == 0) {
            return getValue(blockId, metadata, NO_SAVED_NUMBERS);
        }
        int count = input.getAsInt();
        if (count < 0 || count > MAX_SAVED_VALUES) {
            throw new IllegalArgumentException(
                "Palette value with " + count + " saved values (expected 0 to " + MAX_SAVED_VALUES + ")");
        }
        int[] savedNumbers = new int[count];
        for (int i = 0; i < count; i++) {
            savedNumbers[i] = input.getAsInt();
        }
        return getValue(blockId, metadata, savedNumbers);
    }

    /** @throws IllegalArgumentException if the block ID or the metadata is out of range */
    static void checkEntry(int blockId, int metadata) {
        boolean validEntry = blockId >= 0 && blockId <= StateStorage.MAX_BLOCK_ID
            && metadata >= 0
            && metadata <= BlockStates.MAX_METADATA;
        if (!validEntry) {
            throw new IllegalArgumentException(
                "Palette value of block ID " + blockId
                    + " and metadata "
                    + metadata
                    + " (expected a block ID up to "
                    + StateStorage.MAX_BLOCK_ID
                    + " and metadata up to "
                    + BlockStates.MAX_METADATA
                    + ")");
        }
    }
}
