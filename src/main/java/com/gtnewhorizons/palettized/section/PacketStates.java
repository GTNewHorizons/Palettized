package com.gtnewhorizons.palettized.section;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PaletteValueCodec;
import com.gtnewhorizons.palettized.state.StateStorage;

/**
 * Writes the state IDs of {@link StateStorage} in packets as the block ID and the metadata, then
 * {@link BlockState#getSavedIndex} for a state with saved properties. The client and the server have the same property
 * definitions, so the index stands for the same saved values on both.
 */
enum PacketStates implements PaletteValueCodec {

    INSTANCE;

    @Override
    public void writeValue(int value, IntConsumer output) {
        BlockState state = StateStorage.getStateById(value);
        output.accept(state.getBlockId());
        if (!state.getDefinition()
            .hasSavedProperties()) {
            output.accept(state.getMetadata());
            return;
        }
        output.accept(state.getMetadata() | StateCodec.SAVED_VALUES);
        output.accept(state.getSavedIndex());
    }

    /** @throws IllegalArgumentException for a block ID, a metadata, or a saved index out of range */
    @Override
    public int readValue(IntSupplier input) {
        int blockId = input.getAsInt();
        int rawMetadata = input.getAsInt();
        int metadata = rawMetadata & ~StateCodec.SAVED_VALUES;
        StateCodec.checkEntry(blockId, metadata);
        BlockState state = BlockStates.getState(blockId, metadata);
        if ((rawMetadata & StateCodec.SAVED_VALUES) != 0) {
            state = state.withSavedIndex(input.getAsInt());
        }
        return state.getStorageId();
    }
}
