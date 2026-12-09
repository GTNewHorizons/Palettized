package com.gtnewhorizons.palettized.storage;

/**
 * The palettes of an {@link net.minecraft.world.chunk.storage.ExtendedBlockStorage}, which
 * {@code MixinExtendedBlockStorage} adds.
 */
public interface PalettizedSection {

    int SIZE = 4096;

    PalettizedArray palettized$getBlockIds();

    /** Replaces the block IDs, and counts the blocks for {@code isEmpty()} and random ticks. */
    void palettized$setBlockIds(PalettizedArray blockIds);

    PalettizedArray palettized$getMetadata();

    void palettized$setMetadata(PalettizedArray metadata);
}
