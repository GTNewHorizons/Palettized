package com.gtnewhorizons.palettized.storage;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Reads and writes the block IDs or the metadata of a section in the arrays of EndlessIDs' saves and packets.
 *
 * <p>
 * Each array is a layer of 8 or 4 bits of every value, low bits first. A section has the layers up to the highest bit
 * that a value of the section uses. A layer of 4 bits stores the value at index {@code i} in the low half of byte
 * {@code i >> 1} for an even {@code i}. A packet flag names the number of layers of a section.
 *
 * <pre>
 *     BLOCK_IDS  Blocks (8)  Add (4)        BlocksB2Hi (4)  BlocksB3 (8)   flag 0 to 3
 *     METADATA   Data (4)    Data1High (4)  Data2 (8)                      flag 1 to 3
 * </pre>
 */
public enum EndlessIdsFormat {

    BLOCK_IDS(new String[] { "Blocks", "Add", "BlocksB2Hi", "BlocksB3" }, new int[] { 8, 4, 4, 8 }, "Blocks16", 0) {

        @Override
        PalettizedArray getArray(PalettizedSection section) {
            return section.palettized$getBlockIds();
        }

        @Override
        void setArray(PalettizedSection section, PalettizedArray array) {
            section.palettized$setBlockIds(array);
        }
    },
    METADATA(new String[] { "Data", "Data1High", "Data2" }, new int[] { 4, 4, 8 }, "Data16", 1) {

        @Override
        PalettizedArray getArray(PalettizedSection section) {
            return section.palettized$getMetadata();
        }

        @Override
        void setArray(PalettizedSection section, PalettizedArray array) {
            section.palettized$setMetadata(array);
        }
    };

    private final String[] layerTags;
    private final int[] layerBits;
    // NotEnoughIDs saves one array of 16-bit values under this tag
    private final String shortsTag;
    private final int oneLayerFlag;

    EndlessIdsFormat(String[] layerTags, int[] layerBits, String shortsTag, int oneLayerFlag) {
        this.layerTags = layerTags;
        this.layerBits = layerBits;
        this.shortsTag = shortsTag;
        this.oneLayerFlag = oneLayerFlag;
    }

    abstract PalettizedArray getArray(PalettizedSection section);

    abstract void setArray(PalettizedSection section, PalettizedArray array);

    public void writeNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        writeNbt(getArray((PalettizedSection) section), sectionTag);
    }

    public void readNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        setArray((PalettizedSection) section, readNbt(sectionTag));
    }

    public void writeChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        int flagsPosition = buffer.position();
        buffer.position(flagsPosition + Integer.BYTES);
        int flags = 0;
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                flags |= writePacket(getArray((PalettizedSection) sections[i]), buffer) << i * 2;
            }
        }
        buffer.putInt(flagsPosition, flags);
    }

    public void readChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        int flags = buffer.getInt();
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                setArray((PalettizedSection) sections[i], readPacket(buffer, flags >>> i * 2 & 0b11));
            }
        }
    }

    public void writeCubePacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        int flagPosition = buffer.position();
        buffer.put((byte) 0);
        buffer.put(flagPosition, (byte) writePacket(getArray((PalettizedSection) section), buffer));
    }

    public void readCubePacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        int flag = buffer.get();
        setArray((PalettizedSection) section, readPacket(buffer, flag));
    }

    public void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        setArray((PalettizedSection) to, getArray((PalettizedSection) from).copy());
    }

    void writeNbt(PalettizedArray array, NBTTagCompound sectionTag) {
        int[] values = array.copyValues();
        int layers = countLayers(values);
        for (int layer = 0; layer < layers; layer++) {
            sectionTag.setByteArray(layerTags[layer], encodeLayer(values, layer));
        }
    }

    PalettizedArray readNbt(NBTTagCompound sectionTag) {
        int[] values = new int[PalettizedSection.SIZE];
        if (sectionTag.hasKey(shortsTag)) {
            ShortBuffer shorts = ByteBuffer.wrap(sectionTag.getByteArray(shortsTag))
                .asShortBuffer();
            for (int i = 0; i < values.length && i < shorts.limit(); i++) {
                values[i] = shorts.get(i) & 0xFFFF;
            }
            return new PalettizedArray(values);
        }
        for (int layer = 0; layer < layerTags.length; layer++) {
            // a missing tag is a layer that no value of the section reaches
            if (sectionTag.hasKey(layerTags[layer])) {
                decodeLayer(sectionTag.getByteArray(layerTags[layer]), layer, values);
            }
        }
        return new PalettizedArray(values);
    }

    /** Writes the layers that the values need, and returns the packet flag of the layers. */
    int writePacket(PalettizedArray array, ByteBuffer buffer) {
        int[] values = array.copyValues();
        int layers = countLayers(values);
        for (int layer = 0; layer < layers; layer++) {
            buffer.put(encodeLayer(values, layer));
        }
        return oneLayerFlag + layers - 1;
    }

    PalettizedArray readPacket(ByteBuffer buffer, int flag) {
        int[] values = new int[PalettizedSection.SIZE];
        int layers = flag - oneLayerFlag + 1;
        for (int layer = 0; layer < layers; layer++) {
            byte[] layerBytes = new byte[countLayerBytes(layer)];
            buffer.get(layerBytes);
            decodeLayer(layerBytes, layer, values);
        }
        return new PalettizedArray(values);
    }

    /** Returns the packet flag of the layers that the values of {@code array} need. */
    public int computeFlag(PalettizedArray array) {
        return oneLayerFlag + countLayers(array.copyValues()) - 1;
    }

    /** Returns layer {@code layer} of the values of {@code array}, or null when no value reaches the layer. */
    @Nullable
    public byte[] copyLayer(PalettizedArray array, int layer) {
        int[] values = array.copyValues();
        return layer < countLayers(values) ? encodeLayer(values, layer) : null;
    }

    private int countLayers(int[] values) {
        int highBits = 0;
        for (int value : values) {
            highBits |= value;
        }
        int layers = 1;
        int coveredBits = layerBits[0];
        while (layers < layerBits.length && highBits >>> coveredBits != 0) {
            coveredBits += layerBits[layers++];
        }
        return layers;
    }

    private byte[] encodeLayer(int[] values, int layer) {
        int shift = countBitsBelow(layer);
        byte[] layerBytes = new byte[countLayerBytes(layer)];
        for (int i = 0; i < values.length; i++) {
            int part = values[i] >>> shift;
            if (layerBits[layer] == Byte.SIZE) {
                layerBytes[i] = (byte) part;
            } else {
                layerBytes[i >> 1] |= (byte) ((part & 0xF) << ((i & 1) << 2));
            }
        }
        return layerBytes;
    }

    private void decodeLayer(byte[] layerBytes, int layer, int[] values) {
        int shift = countBitsBelow(layer);
        for (int i = 0; i < values.length; i++) {
            int part;
            if (layerBits[layer] == Byte.SIZE) {
                part = i < layerBytes.length ? layerBytes[i] & 0xFF : 0;
            } else {
                part = i >> 1 < layerBytes.length ? layerBytes[i >> 1] >> ((i & 1) << 2) & 0xF : 0;
            }
            values[i] |= part << shift;
        }
    }

    private int countBitsBelow(int layer) {
        int bits = 0;
        for (int i = 0; i < layer; i++) {
            bits += layerBits[i];
        }
        return bits;
    }

    private int countLayerBytes(int layer) {
        return PalettizedSection.SIZE * layerBits[layer] / Byte.SIZE;
    }
}
