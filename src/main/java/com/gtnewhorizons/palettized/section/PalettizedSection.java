package com.gtnewhorizons.palettized.section;

import javax.annotation.Nullable;

import net.minecraft.block.Block;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/**
 * The state palette of an {@link net.minecraft.world.chunk.storage.ExtendedBlockStorage}, which
 * {@code MixinExtendedBlockStorage} adds. The values of the array are state IDs, and the objects are the
 * {@link com.gtnewhorizons.palettized.state.BlockState} of each ID.
 */
public interface PalettizedSection {

    int SIZE = 4096;

    PalettizedArray palettized$getStates();

    /**
     * Replaces the states, and counts the blocks for {@code isEmpty()} and random ticks.
     *
     * @param paletteCounts the number of entries with each palette value, or null to count every entry
     */
    void palettized$setStates(PalettizedArray states, @Nullable int[] paletteCounts);

    /** Sets the block and metadata of an entry in one step, and updates the block counts. */
    void palettized$setBlockState(int x, int y, int z, Block block, int metadata);
}
