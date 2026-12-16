package com.gtnewhorizons.palettized.section;

import javax.annotation.Nullable;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.state.SavedValueNumbers;
import com.gtnewhorizons.palettized.state.StateStorage;

/**
 * Maps the state IDs of {@link StateStorage}. In a loaded section, the values of the section's {@link PalettizedArray}
 * are these IDs.
 */
enum RuntimeStates implements StateCodec {

    INSTANCE;

    @Override
    public int getBlockId(int value) {
        return StateStorage.getStateById(value)
            .getBlockId();
    }

    @Override
    public int getMetadata(int value) {
        return StateStorage.getStateById(value)
            .getMetadata();
    }

    @Nullable
    @Override
    public int[] getSavedNumbers(int value) {
        BlockState state = StateStorage.getStateById(value);
        return state.getDefinition()
            .hasSavedProperties() ? SavedValueNumbers.numberSavedValues(state) : null;
    }

    // a state saved before the block had saved properties doesn't have numbers. The state gets the default values
    @Override
    public int getValue(int blockId, int metadata, int[] savedNumbers) {
        BlockState state = BlockStates.getState(blockId, metadata);
        boolean hasSavedValues = savedNumbers.length > 0 && state.getDefinition()
            .hasSavedProperties();
        return (hasSavedValues ? SavedValueNumbers.readSavedValues(state, savedNumbers) : state).getStorageId();
    }
}
