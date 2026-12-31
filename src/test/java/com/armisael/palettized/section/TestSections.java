package com.armisael.palettized.section;

import java.util.Arrays;
import java.util.Objects;
import java.util.Random;

import net.minecraft.nbt.NBTTagCompound;

import com.armisael.palettized.api.TestArrays;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/** Generates the values and the saved tags of sections for tests. */
public final class TestSections {

    private static final int NIBBLE_BITS = 4;
    public static final int MAX_BLOCK_ID = 0xFFFFFF;
    public static final int MAX_METADATA = 0xFFFF;

    private TestSections() {}

    /**
     * Returns the values of a section from the pool of {@link TestArrays#pickDistinct}. Entry 0 has the first value of
     * the pool, and entry 1 the last.
     */
    public static int[] generateValues(long seed, int distinctValues, int maxValue) {
        Random random = new Random(seed + Objects.hash(distinctValues, maxValue));
        int[] pool = TestArrays.pickDistinct(random, distinctValues, maxValue);
        int[] values = new int[IPalettizedSection.SIZE];
        for (int i = 0; i < values.length; i++) {
            values[i] = pool[random.nextInt(pool.length)];
        }
        values[0] = pool[0];
        values[1] = pool[pool.length - 1];
        return values;
    }

    /** Returns metadata for each block ID, so a section has as many states as distinct block IDs. */
    public static int[] deriveMetadata(int[] blockIds) {
        int[] metadata = new int[blockIds.length];
        for (int i = 0; i < blockIds.length; i++) {
            metadata[i] = blockIds[i] & MAX_METADATA;
        }
        return metadata;
    }

    /** Returns the state value that {@code states} gives each pair of block ID and metadata. */
    public static int[] encodeStates(IStateCodec states, int[] blockIds, int[] metadata) {
        int[] values = new int[blockIds.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getValue(blockIds[i], metadata[i], IStateCodec.NO_SAVED_NUMBERS);
        }
        return values;
    }

    public static int[] decodeBlockIds(IStateCodec states, PalettizedArray<?> array) {
        int[] values = new int[IPalettizedSection.SIZE];
        array.copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getBlockId(values[i]);
        }
        return values;
    }

    public static int[] decodeMetadata(IStateCodec states, PalettizedArray<?> array) {
        int[] values = new int[IPalettizedSection.SIZE];
        array.copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getMetadata(values[i]);
        }
        return values;
    }

    /**
     * Returns the terrain of a section whose palette has one entry, of block ID {@code paletteBlockId}. Entry 1 has
     * index 3, and index 3 is past the palette. The other entries have index 0.
     */
    public static byte[] createDamagedIndexTerrain(int paletteBlockId) {
        final int BITS = 2;
        final int WORD_BYTES = IPalettizedSection.SIZE * BITS / Byte.SIZE;
        // the size 4096 as a VarInt, the bits, the palette length, and the block ID and metadata of the entry
        byte[] header = { (byte) 0x80, 0x20, BITS, 1, (byte) paletteBlockId, 0 };
        // two bytes of uniform light follow the words
        byte[] terrain = Arrays.copyOf(header, header.length + WORD_BYTES + 2);
        terrain[header.length] = 0b1100;
        return terrain;
    }

    /** Returns a section tag in EndlessIDs' format. The tag also has a light array that the rewrites don't change. */
    public static NBTTagCompound createEndlessIdsSection(int y, int[] blockIds, int[] metadata) {
        final int LIGHT_BYTES = IPalettizedSection.SIZE / 2;
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setByte("Y", (byte) y);
        sectionTag.setByteArray("BlockLight", new byte[LIGHT_BYTES]);
        writeEndlessIdsValues(EndlessIdsFormat.BLOCK_IDS, blockIds, sectionTag);
        writeEndlessIdsValues(EndlessIdsFormat.METADATA, metadata, sectionTag);
        return sectionTag;
    }

    public static void writeEndlessIdsValues(EndlessIdsFormat format, int[] values, NBTTagCompound sectionTag) {
        if (format == EndlessIdsFormat.BLOCK_IDS) {
            setLayer(sectionTag, "Blocks", values, 0, Byte.SIZE);
            setLayer(sectionTag, "Add", values, 8, NIBBLE_BITS);
            setLayer(sectionTag, "BlocksB2Hi", values, 12, NIBBLE_BITS);
            setLayer(sectionTag, "BlocksB3", values, 16, Byte.SIZE);
        } else {
            setLayer(sectionTag, "Data", values, 0, NIBBLE_BITS);
            setLayer(sectionTag, "Data1High", values, 4, NIBBLE_BITS);
            setLayer(sectionTag, "Data2", values, 8, Byte.SIZE);
        }
    }

    // EndlessIDs leaves out the tag of a layer above the highest bit of the values
    private static void setLayer(NBTTagCompound sectionTag, String tag, int[] values, int shift, int bits) {
        byte[] layer = new byte[values.length * bits / Byte.SIZE];
        int allBits = 0;
        for (int i = 0; i < values.length; i++) {
            allBits |= values[i];
            if (bits == Byte.SIZE) {
                layer[i] = (byte) (values[i] >>> shift);
            } else {
                layer[i >> 1] |= (byte) ((values[i] >>> shift & 0xF) << (i & 1) * NIBBLE_BITS);
            }
        }
        if (shift == 0 || allBits >>> shift != 0) {
            sectionTag.setByteArray(tag, layer);
        }
    }

    public static int[] readEndlessIdsValues(EndlessIdsFormat format, NBTTagCompound sectionTag) {
        int[] values = new int[IPalettizedSection.SIZE];
        format.readValues(sectionTag, values);
        return values;
    }
}
