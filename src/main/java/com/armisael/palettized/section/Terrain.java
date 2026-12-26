package com.armisael.palettized.section;

import javax.annotation.Nullable;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/** The blocks and the light of one section, as {@link TerrainFormat} saves them. Don't write into the arrays. */
public final class Terrain<T> {

    private final PalettizedArray<T> states;
    private final byte[] blockLight;
    @Nullable
    private final byte[] skyLight;

    /** @param skyLight null in a world without sky */
    public Terrain(PalettizedArray<T> states, byte[] blockLight, @Nullable byte[] skyLight) {
        this.states = states;
        this.blockLight = blockLight;
        this.skyLight = skyLight;
    }

    public PalettizedArray<T> states() {
        return states;
    }

    public byte[] blockLight() {
        return blockLight;
    }

    @Nullable
    public byte[] skyLight() {
        return skyLight;
    }
}
