package com.gtnewhorizons.palettized.section;

import com.gtnewhorizons.palettized.state.BlockStates;

/** Maps the state IDs of {@link BlockStates}. In the game, the values of a section's state array are these IDs. */
enum RuntimeStates implements StateCodec {

    INSTANCE;

    @Override
    public int getBlockId(int value) {
        return BlockStates.getStateById(value)
            .getBlockId();
    }

    @Override
    public int getMetadata(int value) {
        return BlockStates.getStateById(value)
            .getMetadata();
    }

    @Override
    public int getValue(int blockId, int metadata) {
        return BlockStates.getState(blockId, metadata)
            .getId();
    }
}
