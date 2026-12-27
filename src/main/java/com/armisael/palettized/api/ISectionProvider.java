package com.armisael.palettized.api;

import javax.annotation.Nullable;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Implement {@code ISectionProvider} on {@link Chunk} when {@link Chunk#getBlockStorageArray} doesn't have all sections
 * of the chunk. Block state lookups then call {@link #palettized$getSection}.
 */
public interface ISectionProvider {

    /**
     * Returns the section that starts at the block height {@code sectionY << 4}, or null when the chunk doesn't have
     * the section. {@code sectionY} can be outside the world.
     */
    @Nullable
    ExtendedBlockStorage palettized$getSection(int sectionY);
}
