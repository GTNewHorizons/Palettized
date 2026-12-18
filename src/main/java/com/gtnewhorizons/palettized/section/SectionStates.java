package com.gtnewhorizons.palettized.section;

import java.util.function.ToIntFunction;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.state.StateStorage;

/**
 * Splits a section's {@link PalettizedArray} of states into an array of block IDs and an array of metadata, and joins
 * the two into a {@link PalettizedArray} of states. EndlessIDs' arrays, packets and saves keep the two apart.
 */
public final class SectionStates {

    private SectionStates() {}

    public static PalettizedArray<?> copyBlockIds(PalettizedArray<?> states) {
        return copyComponent(states, BlockState::getBlockId);
    }

    public static PalettizedArray<?> copyMetadata(PalettizedArray<?> states) {
        return copyComponent(states, BlockState::getMetadata);
    }

    /** Overwrites {@code blockIds} with the block ID of each entry of {@code states}. */
    public static void copyBlockIds(PalettizedArray<?> states, int[] blockIds) {
        copyComponent(states, blockIds, BlockState::getBlockId);
    }

    /** Overwrites {@code metadata} with the metadata of each entry of {@code states}. */
    public static void copyMetadata(PalettizedArray<?> states, int[] metadata) {
        copyComponent(states, metadata, BlockState::getMetadata);
    }

    public static PalettizedArray<BlockState> joinStates(PalettizedArray<?> blockIds, PalettizedArray<?> metadata) {
        int[] blockIdValues = new int[PalettizedSection.SIZE];
        int[] metadataValues = new int[PalettizedSection.SIZE];
        blockIds.copyValues(blockIdValues);
        metadata.copyValues(metadataValues);
        return joinStates(blockIdValues, metadataValues);
    }

    /** Overwrites {@code blockIds} with the state IDs. */
    static PalettizedArray<BlockState> joinStates(int[] blockIds, int[] metadata) {
        int previousBlockId = -1;
        int previousMetadata = -1;
        int stateId = 0;
        for (int i = 0; i < blockIds.length; i++) {
            if (blockIds[i] != previousBlockId || metadata[i] != previousMetadata) {
                previousBlockId = blockIds[i];
                previousMetadata = metadata[i];
                stateId = BlockStates.getState(previousBlockId, previousMetadata)
                    .getStorageId();
            }
            blockIds[i] = stateId;
        }
        return PalettizedArray.copyOf(blockIds, StateStorage::getStateById);
    }

    private static PalettizedArray<?> copyComponent(PalettizedArray<?> states, ToIntFunction<BlockState> component) {
        int[] values = new int[PalettizedSection.SIZE];
        copyComponent(states, values, component);
        return PalettizedArray.copyOf(values, null);
    }

    private static void copyComponent(PalettizedArray<?> states, int[] values, ToIntFunction<BlockState> component) {
        states.copyValues(values);
        int previousStateId = -1;
        int previousValue = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] != previousStateId) {
                previousStateId = values[i];
                previousValue = component.applyAsInt(StateStorage.getStateById(previousStateId));
            }
            values[i] = previousValue;
        }
    }
}
