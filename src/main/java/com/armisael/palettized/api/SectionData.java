package com.armisael.palettized.api;

import javax.annotation.Nullable;

public final class SectionData {

    private final int[] blockIds;
    private final int[] metadata;
    private final byte[] blockLight;
    @Nullable
    private final byte[] skyLight;

    public SectionData(int[] blockIds, int[] metadata, byte[] blockLight, @Nullable byte[] skyLight) {
        this.blockIds = blockIds;
        this.metadata = metadata;
        this.blockLight = blockLight;
        this.skyLight = skyLight;
    }

    /** Returns the 4,096 block IDs. The block at x, y, z in the section is at {@code [y << 8 | z << 4 | x]}. */
    public int[] getBlockIds() {
        return blockIds;
    }

    /** Returns the metadata of each block, in the order of {@link #getBlockIds}. */
    public int[] getMetadata() {
        return metadata;
    }

    /** Returns the block light in the layout of vanilla's {@code BlockLight} tag. */
    public byte[] getBlockLight() {
        return blockLight;
    }

    /**
     * Returns the skylight in the layout of vanilla's {@code SkyLight} tag. Ignore the skylight in a world without sky.
     * There it can be {@code null}, dark, or full.
     */
    @Nullable
    public byte[] getSkyLight() {
        return skyLight;
    }
}
