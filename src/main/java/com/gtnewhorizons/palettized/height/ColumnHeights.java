package com.gtnewhorizons.palettized.height;

import java.util.Arrays;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/**
 * Saves the height map of a chunk column as the column's lowest height, then the ints of {@link PalettizedArrayCodec}
 * for each height's distance above the lowest. Reads that tag, and vanilla's height map from a save without the tag.
 * {@code Chunk.heightMap} stays an {@code int[]} in a loaded chunk.
 */
public final class ColumnHeights {

    public static final int SIZE = 256;
    public static final String TAG = "PalettizedHeights";
    private static final String VANILLA_TAG = "HeightMap";

    private ColumnHeights() {}

    /** @throws IllegalArgumentException if {@code heights} doesn't have {@link #SIZE} entries */
    public static void writeNbt(int[] heights, NBTTagCompound levelTag) {
        checkSize(heights);

        int lowest = heights[0];
        for (int height : heights) {
            lowest = Math.min(lowest, height);
        }
        int[] offsets = new int[SIZE];
        for (int i = 0; i < SIZE; i++) {
            offsets[i] = heights[i] - lowest;
        }

        int[] palettized = PalettizedArrayCodec.writeInts(PalettizedArray.copyOf(offsets, null));
        int[] saved = new int[1 + palettized.length];
        saved[0] = lowest;
        System.arraycopy(palettized, 0, saved, 1, palettized.length);
        levelTag.setIntArray(TAG, saved);
    }

    private static void checkSize(int[] heights) {
        if (heights.length != SIZE) {
            throw new IllegalArgumentException("Height map of " + heights.length + " entries (expected " + SIZE + ")");
        }
    }

    /**
     * Falls back to vanilla's tag, then to heights of 0.
     *
     * @throws IllegalArgumentException if a tag is damaged
     */
    public static int[] readNbt(NBTTagCompound levelTag) {
        if (levelTag.hasKey(TAG, Constants.NBT.TAG_INT_ARRAY)) {
            return readPalettized(levelTag.getIntArray(TAG));
        }
        if (levelTag.hasKey(VANILLA_TAG, Constants.NBT.TAG_INT_ARRAY)) {
            int[] heights = levelTag.getIntArray(VANILLA_TAG);
            checkSize(heights);
            return heights;
        }
        return new int[SIZE];
    }

    private static int[] readPalettized(int[] saved) {
        if (saved.length == 0) {
            throw new IllegalArgumentException(
                "Height map tag without ints (expected the lowest height, then the ints of the palettized array)");
        }

        int lowest = saved[0];
        int[] heights = new int[SIZE];
        PalettizedArrayCodec.readInts(Arrays.copyOfRange(saved, 1, saved.length), SIZE, null)
            .copyValues(heights);
        for (int i = 0; i < SIZE; i++) {
            heights[i] += lowest;
        }
        return heights;
    }
}
