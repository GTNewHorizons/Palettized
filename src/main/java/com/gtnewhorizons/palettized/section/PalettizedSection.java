package com.gtnewhorizons.palettized.section;

import net.minecraft.block.Block;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.state.BlockState;

/**
 * The state palette that {@code MixinExtendedBlockStorage} adds to
 * {@link net.minecraft.world.chunk.storage.ExtendedBlockStorage}. The values of the array are state IDs, and the
 * objects are the {@link com.gtnewhorizons.palettized.state.BlockState} of each ID.
 */
public interface PalettizedSection {

    int SIZE = 4096;

    PalettizedArray<BlockState> palettized$getStates();

    /** Replaces the states, and counts the blocks for {@code isEmpty()} and random ticks. */
    void palettized$setStates(PalettizedArray<BlockState> states);

    /**
     * when blocks changed since the last call or the last {@link #palettized$setStates}
     * Drops the states that no block has, and stores the indices in the fewest bits.
     */
    void palettized$narrowChangedStates();

    /** Sets the block and metadata of an entry in one step, and updates the block counts. */
    void palettized$setBlockState(int x, int y, int z, Block block, int metadata);
}
