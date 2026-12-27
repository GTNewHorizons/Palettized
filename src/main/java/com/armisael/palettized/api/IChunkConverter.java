package com.armisael.palettized.api;

import java.io.IOException;

import net.minecraft.nbt.NBTTagCompound;

/**
 * Adds a mod's data to every chunk of a world, the first time the world loads with the mod. The conversion runs before
 * any chunk loads, and after FML restores the world's block IDs. Register a converter with
 * {@link PalettizedChunks#registerConverter} before a world loads.
 */
public interface IChunkConverter {

    /** Returns the name that marks the converter as finished in level.dat, such as the mod ID. */
    String getName();

    /**
     * Changes the NBT of one chunk before the chunk is saved. Several threads call this method at once.
     *
     * <p>
     * The blocks of each tag in {@code Level.Sections} are in Palettized's format. Read the blocks with
     * {@link PalettizedSections}.
     *
     * <p>
     * A chunk doesn't have a tag for each empty section. A converter can add the tag, with the section's {@code Y} of 0
     * to 15. A tag without blocks is a section of air in full skylight, and only its other tags are saved.
     *
     * @throws IOException if the chunk can't be converted. After this or an unchecked exception, the world doesn't load
     *                     and the Anvil files of the dimension stay
     */
    void convertChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException;
}
