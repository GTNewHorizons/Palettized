package com.gtnewhorizons.palettized.biome;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/** The biome palette ({@link ColumnBiomes}) that {@code MixinChunkBiomes} adds to chunks. */
public interface PalettizedColumn {

    /** Returns a new palette while the biome array is handed out. */
    PalettizedArray<?> palettized$getBiomes();

    void palettized$setBiomes(PalettizedArray<?> biomes);

    /** Collapses a handed-out biome array, and narrows the palette. */
    void palettized$narrowBiomes();
}
