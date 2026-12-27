package com.armisael.palettized.section;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.armisael.palettized.api.ISectionProvider;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/**
 * The state palette that {@code MixinExtendedBlockStorage} adds to
 * {@link net.minecraft.world.chunk.storage.ExtendedBlockStorage}. The values of the array are state IDs, and the
 * objects are the {@link BlockState} of each ID.
 */
public interface IPalettizedSection {

    int SIZE = 4096;

    /** Returns the section at the block height {@code y}, or null when the chunk doesn't have the section. */
    @Nullable
    static IPalettizedSection findSection(Chunk chunk, int y) {
        int sectionY = y >> 4;
        if (chunk instanceof ISectionProvider provider) {
            return (IPalettizedSection) provider.palettized$getSection(sectionY);
        }
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        return sectionY >= 0 && sectionY < sections.length ? (IPalettizedSection) sections[sectionY] : null;
    }

    PalettizedArray<BlockState> palettized$getStates();

    /** Replaces the states, and counts the blocks for {@code isEmpty()} and random ticks. */
    void palettized$setStates(PalettizedArray<BlockState> states);

    /**
     * when blocks changed since the last call or the last {@link #palettized$setStates}
     * Drops the states that no block has, and stores the indices in the fewest bits.
     */
    void palettized$narrowChangedStates();

    /**
     * Sets the block and metadata of an entry in one step with the default saved values, and updates the block counts.
     */
    void palettized$setBlockState(int x, int y, int z, Block block, int metadata);

    BlockState palettized$getState(int x, int y, int z);

    /** Sets the state of an entry, and updates the block counts. */
    void palettized$setState(int x, int y, int z, BlockState state);

    /** Drops the array of each light layer whose entries all have one value. */
    void palettized$narrowLight();

    /**
     * Returns the layer's {@link SectionLight#BYTES} bytes, which callers don't write into, or {@code null} for the sky
     * layer of a world without sky.
     */
    @Nullable
    byte[] palettized$getLightBytes(LightLayer layer);

    /** Takes {@code lightBytes} as the layer's storage, or as one value when its entries all have one value. */
    void palettized$setLightBytes(LightLayer layer, byte[] lightBytes);
}
