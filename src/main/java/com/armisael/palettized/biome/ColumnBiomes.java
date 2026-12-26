package com.armisael.palettized.biome;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants;

import com.falsepattern.endlessids.constants.ExtendedConstants;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/**
 * Biome palettes of chunk columns in saves, packets, and EndlessIDs' array, and the biome tags saved before Palettized.
 * {@link #UNSET} marks an entry whose biome isn't computed yet. Arrays of one biome are shared.
 */
public final class ColumnBiomes {

    public static final int SIZE = 256;
    public static final int UNSET = ExtendedConstants.biomeIDNull;
    public static final String TAG = "PalettizedBiomes";
    // a biome ID is a VarInt of up to 3 bytes
    public static final int MAX_PACKET_BYTES = PalettizedArrayCodec.countMaxPacketBytes(SIZE, 3);

    // EndlessIDs' tag has 2 bytes per entry, low byte first, and vanilla's has 1
    private static final String ENDLESS_IDS_TAG = "Biomes16v2";
    private static final String VANILLA_TAG = "Biomes";
    private static final int VANILLA_UNSET = 0xFF;

    // set() copies a 0-bit array instead of changing it, so the 0-bit arrays here can be shared. Chunks load on several
    // threads
    private static final ConcurrentMap<Integer, PalettizedArray<?>> SINGLE_BIOMES = new ConcurrentHashMap<>();

    private ColumnBiomes() {}

    public static PalettizedArray<?> getUnset() {
        return getSharedArray(UNSET);
    }

    private static PalettizedArray<?> getSharedArray(int biomeId) {
        PalettizedArray<?> shared = SINGLE_BIOMES.get(biomeId);
        return shared != null ? shared
            : SINGLE_BIOMES.computeIfAbsent(biomeId, sharedId -> new PalettizedArray<>(SIZE, sharedId, null));
    }

    /** Returns {@link PalettizedArray#narrow}, shared when one biome remains. */
    public static PalettizedArray<?> narrow(PalettizedArray<?> biomes) {
        return shareSingleBiome(biomes.narrow());
    }

    private static PalettizedArray<?> shareSingleBiome(PalettizedArray<?> biomes) {
        if (biomes.getPaletteSize() != 1 || isShared(biomes)) {
            return biomes;
        }
        // a restored array reads 0 past its palette, so one palette value doesn't mean one biome
        int[] values = new int[SIZE];
        biomes.copyValues(values);
        return hasOneValue(values) ? getSharedArray(values[0]) : biomes;
    }

    private static boolean isShared(PalettizedArray<?> biomes) {
        return biomes.getPaletteSize() == 1 && SINGLE_BIOMES.get(biomes.get(0)) == biomes;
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
    public static PalettizedArray<?> copy(PalettizedArray<?> biomes) {
        return isShared(biomes) ? biomes : biomes.copy();
    }

    public static short[] expand(PalettizedArray<?> biomes) {
        int[] values = new int[SIZE];
        biomes.copyValues(values);
        short[] expanded = new short[values.length];
        for (int i = 0; i < values.length; i++) {
            expanded[i] = (short) values[i];
        }
        return expanded;
    }

    public static PalettizedArray<?> copyOf(short[] expanded) {
        int[] values = new int[SIZE];
        for (int i = 0; i < values.length; i++) {
            values[i] = expanded[i] & ExtendedConstants.biomeIDMask;
        }
        return createBiomes(values);
    }

    static PalettizedArray<?> createBiomes(int[] values) {
        return hasOneValue(values) ? getSharedArray(values[0]) : PalettizedArray.copyOf(values, null);
    }

    /**
     * Falls back to EndlessIDs' tag, then vanilla's, then unset biomes.
     *
     * @throws IllegalArgumentException if Palettized's tag is damaged
     */
    public static PalettizedArray<?> readNbt(NBTTagCompound levelTag) {
        if (levelTag.hasKey(TAG, Constants.NBT.TAG_INT_ARRAY)) {
            return shareSingleBiome(PalettizedArrayCodec.readInts(levelTag.getIntArray(TAG), SIZE, null));
        }
        if (levelTag.hasKey(ENDLESS_IDS_TAG, Constants.NBT.TAG_BYTE_ARRAY)) {
            return readEndlessIdsBiomes(levelTag.getByteArray(ENDLESS_IDS_TAG));
        }
        if (levelTag.hasKey(VANILLA_TAG, Constants.NBT.TAG_BYTE_ARRAY)) {
            return readVanillaBiomes(levelTag.getByteArray(VANILLA_TAG));
        }
        return getUnset();
    }

    private static PalettizedArray<?> readEndlessIdsBiomes(byte[] biomeBytes) {
        int[] values = new int[SIZE];
        for (int i = 0; i < values.length; i++) {
            values[i] = 2 * i + 1 < biomeBytes.length
                ? (biomeBytes[2 * i] & 0xFF | (biomeBytes[2 * i + 1] & 0xFF) << Byte.SIZE)
                : UNSET;
        }
        return createBiomes(values);
    }

    private static PalettizedArray<?> readVanillaBiomes(byte[] biomeBytes) {
        int[] values = new int[SIZE];
        for (int i = 0; i < values.length; i++) {
            int biomeId = i < biomeBytes.length ? biomeBytes[i] & 0xFF : VANILLA_UNSET;
            values[i] = biomeId == VANILLA_UNSET ? UNSET : biomeId;
        }
        return createBiomes(values);
    }

    public static void writeNbt(PalettizedArray<?> biomes, NBTTagCompound levelTag) {
        levelTag.setIntArray(TAG, PalettizedArrayCodec.writeInts(biomes));
    }

    /** Replaces EndlessIDs' and vanilla's biome tags with {@link #TAG}. */
    public static void convertNbt(NBTTagCompound levelTag) {
        if (!levelTag.hasKey(TAG, Constants.NBT.TAG_INT_ARRAY)) {
            writeNbt(readNbt(levelTag), levelTag);
        }
        levelTag.removeTag(ENDLESS_IDS_TAG);
        levelTag.removeTag(VANILLA_TAG);
    }

    public static void writePacket(PalettizedArray<?> biomes, ByteBuffer buffer) {
        PalettizedArrayCodec.writePacket(biomes, buffer);
    }

    /** @throws IllegalArgumentException if the bytes are damaged or end early */
    public static PalettizedArray<?> readPacket(ByteBuffer buffer) {
        return shareSingleBiome(PalettizedArrayCodec.readPacket(buffer, SIZE, null));
    }
}
