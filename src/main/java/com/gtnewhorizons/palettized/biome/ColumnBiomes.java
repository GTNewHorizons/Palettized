package com.gtnewhorizons.palettized.biome;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants;

import com.falsepattern.endlessids.constants.ExtendedConstants;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/** Converts column biomes to and from EndlessIDs' array, and reads the biome tags saved before Palettized. */
public final class ColumnBiomes {

    // a biome ID is a VarInt of up to 3 bytes
    public static final int MAX_PACKET_BYTES = PalettizedArrayCodec
        .countMaxPacketBytes(BiomeLayout.COLUMN.getSize(), 3);

    // EndlessIDs' tag has 2 bytes per entry, low byte first, and vanilla's has 1
    private static final String ENDLESS_IDS_TAG = "Biomes16v2";
    private static final String VANILLA_TAG = "Biomes";
    private static final int VANILLA_UNSET = 0xFF;

    private ColumnBiomes() {}

    public static short[] expand(PalettizedArray<?> biomes) {
        int[] values = new int[BiomeLayout.COLUMN.getSize()];
        biomes.copyValues(values);
        short[] expanded = new short[values.length];
        for (int i = 0; i < values.length; i++) {
            expanded[i] = (short) values[i];
        }
        return expanded;
    }

    public static PalettizedArray<?> copyOf(short[] expanded) {
        int[] values = new int[BiomeLayout.COLUMN.getSize()];
        for (int i = 0; i < values.length; i++) {
            values[i] = expanded[i] & ExtendedConstants.biomeIDMask;
        }
        return BiomeLayout.COLUMN.createBiomes(values);
    }

    /**
     * Falls back to EndlessIDs' tag, then vanilla's, then unset biomes.
     *
     * @throws IllegalArgumentException if Palettized's tag is damaged or of another layout version
     */
    public static PalettizedArray<?> readNbt(NBTTagCompound levelTag) {
        if (BiomeLayout.COLUMN.hasNbt(levelTag)) {
            return BiomeLayout.COLUMN.readNbt(levelTag);
        }
        if (levelTag.hasKey(ENDLESS_IDS_TAG, Constants.NBT.TAG_BYTE_ARRAY)) {
            return readEndlessIdsBiomes(levelTag.getByteArray(ENDLESS_IDS_TAG));
        }
        if (levelTag.hasKey(VANILLA_TAG, Constants.NBT.TAG_BYTE_ARRAY)) {
            return readVanillaBiomes(levelTag.getByteArray(VANILLA_TAG));
        }
        return BiomeLayout.COLUMN.getUnset();
    }

    private static PalettizedArray<?> readEndlessIdsBiomes(byte[] biomeBytes) {
        int[] values = new int[BiomeLayout.COLUMN.getSize()];
        for (int i = 0; i < values.length; i++) {
            values[i] = 2 * i + 1 < biomeBytes.length
                ? (biomeBytes[2 * i] & 0xFF | (biomeBytes[2 * i + 1] & 0xFF) << Byte.SIZE)
                : BiomeLayout.UNSET;
        }
        return BiomeLayout.COLUMN.createBiomes(values);
    }

    private static PalettizedArray<?> readVanillaBiomes(byte[] biomeBytes) {
        int[] values = new int[BiomeLayout.COLUMN.getSize()];
        for (int i = 0; i < values.length; i++) {
            int biomeId = i < biomeBytes.length ? biomeBytes[i] & 0xFF : VANILLA_UNSET;
            values[i] = biomeId == VANILLA_UNSET ? BiomeLayout.UNSET : biomeId;
        }
        return BiomeLayout.COLUMN.createBiomes(values);
    }
}
