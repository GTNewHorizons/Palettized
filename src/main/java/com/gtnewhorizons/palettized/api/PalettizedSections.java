package com.gtnewhorizons.palettized.api;

import java.io.IOException;
import java.util.function.Function;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;

import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.section.PalettizedFormat;

/** {@code PalettizedSections} reads the sections of Palettized's saves for other mods. */
public final class PalettizedSections {

    private PalettizedSections() {}

    /**
     * Returns the block ID of each block of a saved section, by index {@code y << 8 | z << 4 | x}. The IDs are the
     * numeric IDs of the world's FML ID map in level.dat. The method doesn't use the block registry, and works without
     * a loaded world. An index past the palette reads as air.
     *
     * @return {@code null} when the section tag has no Palettized data
     * @throws IOException if the Palettized data is damaged or of another layout version
     */
    @Nullable
    public static int[] readBlockIds(NBTTagCompound sectionTag) throws IOException {
        return readSection(sectionTag, PalettizedFormat::readBlockIds);
    }

    /**
     * Returns the metadata of each block of a saved section, by the index of {@link #readBlockIds}. An index past the
     * palette reads as metadata 0.
     *
     * @return {@code null} when the section tag has no Palettized data
     * @throws IOException if the Palettized data is damaged or of another layout version
     */
    @Nullable
    public static int[] readMetadata(NBTTagCompound sectionTag) throws IOException {
        return readSection(sectionTag, PalettizedFormat::readMetadata);
    }

    @Nullable
    private static int[] readSection(NBTTagCompound sectionTag, Function<NBTTagCompound, int[]> reader)
        throws IOException {
        if (!PalettizedFormat.hasPalettes(sectionTag)) {
            return null;
        }
        try {
            return reader.apply(sectionTag);
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.debug("api.section.damaged reason={}", exception.getMessage());
            throw new IOException(exception.getMessage(), exception);
        }
    }
}
