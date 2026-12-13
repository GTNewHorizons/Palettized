package com.gtnewhorizons.palettized.api;

import javax.annotation.Nullable;

import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.falsepattern.endlessids.constants.ExtendedConstants;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.biome.BiomeLayout;
import com.gtnewhorizons.palettized.section.PalettizedSection;

/**
 * Gets and sets the 3D biomes of sections. 3D biomes are saved, and not sent to clients. Positions are 0 to 15 in the
 * section.
 */
public final class PalettizedBiomes {

    private PalettizedBiomes() {}

    /** Returns {@code null} when the block has the biome of its column. */
    @Nullable
    public static BiomeGenBase getSectionBiome(ExtendedBlockStorage section, int x, int y, int z) {
        PalettizedArray<?> biomes = ((PalettizedSection) section).palettized$getBiomes();
        if (biomes == null) {
            return null;
        }
        int biomeId = biomes.get(computeIndex(x, y, z));
        if (biomeId == BiomeLayout.UNSET) {
            return null;
        }
        BiomeGenBase biome = BiomeGenBase.getBiome(biomeId);
        return biome != null ? biome : BiomeGenBase.plains;
    }

    /** A {@code null} biome clears the 3D biome. Call from the world's thread. */
    public static void setSectionBiome(ExtendedBlockStorage section, int x, int y, int z,
        @Nullable BiomeGenBase biome) {
        PalettizedSection palettized = (PalettizedSection) section;
        PalettizedArray<?> biomes = palettized.palettized$getBiomes();
        if (biomes == null) {
            biomes = BiomeLayout.SECTION.getUnset();
        }
        int biomeId = biome != null ? biome.biomeID & ExtendedConstants.biomeIDMask : BiomeLayout.UNSET;
        PalettizedArray<?> updated = biomes.set(computeIndex(x, y, z), biomeId);
        if (updated != biomes) {
            palettized.palettized$setBiomes(updated);
        }
    }

    private static int computeIndex(int x, int y, int z) {
        return y << 8 | z << 4 | x;
    }
}
