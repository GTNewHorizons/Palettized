package com.gtnewhorizons.palettized.section;

import javax.annotation.Nullable;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/**
 * The palettes of an {@link net.minecraft.world.chunk.storage.ExtendedBlockStorage}, which
 * {@code MixinExtendedBlockStorage} adds.
 */
public interface PalettizedSection {

    int SIZE = 4096;

    PalettizedArray palettized$getBlockIds();

    /**
     * Replaces the block IDs, and counts the blocks for {@code isEmpty()} and random ticks.
     *
     * @param paletteCounts the number of entries with each palette value, or null to count every entry
     */
    void palettized$setBlockIds(PalettizedArray blockIds, @Nullable int[] paletteCounts);

    PalettizedArray palettized$getMetadata();

    void palettized$setMetadata(PalettizedArray metadata);
}
