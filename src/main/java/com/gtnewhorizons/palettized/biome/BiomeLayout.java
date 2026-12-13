package com.gtnewhorizons.palettized.biome;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants;

import com.falsepattern.endlessids.constants.ExtendedConstants;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/**
 * Biome palettes of a chunk column (16 by 16) and of a section (16 by 16 by 16). {@link #UNSET} marks a column entry
 * whose biome isn't computed yet, and a section entry that reads its column. Arrays of one biome are shared.
 */
public enum BiomeLayout {

    COLUMN(256),
    SECTION(4096);

    public static final int UNSET = ExtendedConstants.biomeIDNull;
    public static final String TAG = "PalettizedBiomes";

    private final int size;
    // set() copies a 0-bit array instead of changing it, so the 0-bit arrays here can be shared. Chunks load on several
    // threads
    private final ConcurrentMap<Integer, PalettizedArray<?>> singleBiomes = new ConcurrentHashMap<>();

    BiomeLayout(int size) {
        this.size = size;
    }

    public int getSize() {
        return size;
    }

    public PalettizedArray<?> getUnset() {
        return getSharedArray(UNSET);
    }

    private PalettizedArray<?> getSharedArray(int biomeId) {
        PalettizedArray<?> shared = singleBiomes.get(biomeId);
        return shared != null ? shared
            : singleBiomes.computeIfAbsent(biomeId, sharedId -> new PalettizedArray<>(size, sharedId, null));
    }

    /** Returns {@link PalettizedArray#narrow}, shared when one biome remains. */
    public PalettizedArray<?> narrow(PalettizedArray<?> biomes) {
        return shareSingleBiome(biomes.narrow());
    }

    private PalettizedArray<?> shareSingleBiome(PalettizedArray<?> biomes) {
        if (biomes.getPaletteSize() != 1 || isShared(biomes)) {
            return biomes;
        }
        // a restored array reads 0 past its palette, so one palette value doesn't mean one biome
        int[] values = new int[size];
        biomes.copyValues(values);
        return hasOneValue(values) ? getSharedArray(values[0]) : biomes;
    }

    private boolean isShared(PalettizedArray<?> biomes) {
        return biomes.getPaletteSize() == 1 && singleBiomes.get(biomes.get(0)) == biomes;
    }

    private static boolean hasOneValue(int[] values) {
        for (int value : values) {
            if (value != values[0]) {
                return false;
            }
        }
        return true;
    }

    /** Returns a shared array as it is. */
    public PalettizedArray<?> copy(PalettizedArray<?> biomes) {
        return isShared(biomes) ? biomes : biomes.copy();
    }

    PalettizedArray<?> createBiomes(int[] values) {
        return hasOneValue(values) ? getSharedArray(values[0]) : PalettizedArray.copyOf(values, null);
    }

    public boolean hasNbt(NBTTagCompound tag) {
        return tag.hasKey(TAG, Constants.NBT.TAG_INT_ARRAY);
    }

    public void writeNbt(PalettizedArray<?> biomes, NBTTagCompound tag) {
        tag.setIntArray(TAG, PalettizedArrayCodec.writeInts(biomes));
    }

    /** @throws IllegalArgumentException if the tag is damaged or of another layout version */
    public PalettizedArray<?> readNbt(NBTTagCompound tag) {
        return shareSingleBiome(PalettizedArrayCodec.readInts(tag.getIntArray(TAG), size, null));
    }

    public void writePacket(PalettizedArray<?> biomes, ByteBuffer buffer) {
        PalettizedArrayCodec.writePacket(biomes, buffer);
    }

    /** @throws IllegalArgumentException if the bytes are damaged or end early */
    public PalettizedArray<?> readPacket(ByteBuffer buffer) {
        return shareSingleBiome(PalettizedArrayCodec.readPacket(buffer, size, null));
    }
}
