package com.gtnewhorizons.palettized.section;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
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

    @Override
    public int getValue(int blockId, int metadata) {
        return BlockStates.getState(blockId, metadata)
            .getStorageId();
    }
}
