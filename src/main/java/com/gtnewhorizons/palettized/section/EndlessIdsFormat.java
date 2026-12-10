package com.gtnewhorizons.palettized.section;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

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

    BLOCK_IDS(new String[] { "Blocks", "Add", "BlocksB2Hi", "BlocksB3" }, new int[] { 8, 4, 4, 8 }, "Blocks16", 0,
        BlockIds::resolveBlock) {

        @Override
        PalettizedArray getArray(PalettizedSection section) {
            return section.palettized$getBlockIds();
        }

        @Override
        void setArray(PalettizedSection section, PalettizedArray array) {
            section.palettized$setBlockIds(array, null);
        }
    },
    METADATA(new String[] { "Data", "Data1High", "Data2" }, new int[] { 4, 4, 8 }, "Data16", 1, null) {

        @Override
        PalettizedArray getArray(PalettizedSection section) {
            return section.palettized$getMetadata();
        }

        @Override
        void setArray(PalettizedSection section, PalettizedArray array) {
            section.palettized$setMetadata(array);
        }
    };

    // one buffer per thread: chunks load on Forge's chunk I/O thread and the main thread, and packets arrive on the
    // client thread
    private static final ThreadLocal<int[]> VALUES = ThreadLocal.withInitial(() -> new int[PalettizedSection.SIZE]);
    private static final ThreadLocal<byte[]> LAYER_BYTES = ThreadLocal
        .withInitial(() -> new byte[PalettizedSection.SIZE]);

    private final String[] layerTags;
    private final int[] layerBits;
    // NotEnoughIDs saves one array of 16-bit values under this tag
    private final String shortsTag;
    private final int oneLayerFlag;
    // the resolver of the arrays that the section methods create
    @Nullable
    private final IntFunction<Object> sectionResolver;

    EndlessIdsFormat(String[] layerTags, int[] layerBits, String shortsTag, int oneLayerFlag,
        @Nullable IntFunction<Object> sectionResolver) {
        this.layerTags = layerTags;
        this.layerBits = layerBits;
        this.shortsTag = shortsTag;
        this.oneLayerFlag = oneLayerFlag;
        this.sectionResolver = sectionResolver;
    }

    abstract PalettizedArray getArray(PalettizedSection section);

    abstract void setArray(PalettizedSection section, PalettizedArray array);

    public void writeNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        writeNbt(getArray((PalettizedSection) section), sectionTag);
    }

    public void readNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        setArray((PalettizedSection) section, readNbt(sectionTag, sectionResolver));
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
                setArray((PalettizedSection) sections[i], readPacket(buffer, flags >>> i * 2 & 0b11, sectionResolver));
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
        setArray((PalettizedSection) section, readPacket(buffer, flag, sectionResolver));
    }

    public void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        setArray((PalettizedSection) to, getArray((PalettizedSection) from).copy());
    }

    void writeNbt(PalettizedArray array, NBTTagCompound sectionTag) {
        int[] values = VALUES.get();
        array.copyValues(values);
        int layers = countLayers(values);
        for (int layer = 0; layer < layers; layer++) {
            byte[] layerBytes = new byte[countLayerBytes(layer)];
            encodeLayer(values, layer, layerBytes);
            sectionTag.setByteArray(layerTags[layer], layerBytes);
        }
    }

    PalettizedArray readNbt(NBTTagCompound sectionTag, @Nullable IntFunction<Object> resolver) {
        int[] values = VALUES.get();
        Arrays.fill(values, 0);
        if (sectionTag.hasKey(shortsTag)) {
            ShortBuffer shorts = ByteBuffer.wrap(sectionTag.getByteArray(shortsTag))
                .asShortBuffer();
            for (int i = 0; i < values.length && i < shorts.limit(); i++) {
                values[i] = shorts.get(i) & 0xFFFF;
            }
            return PalettizedArray.copyOf(values, resolver);
        }
        for (int layer = 0; layer < layerTags.length; layer++) {
            // a missing tag is a layer that no value of the section reaches
            if (sectionTag.hasKey(layerTags[layer])) {
                byte[] layerBytes = sectionTag.getByteArray(layerTags[layer]);
                decodeLayer(layerBytes, Math.min(layerBytes.length, countLayerBytes(layer)), layer, values);
            }
        }
        return PalettizedArray.copyOf(values, resolver);
    }

    void removeNbt(NBTTagCompound sectionTag) {
        for (String layerTag : layerTags) {
            sectionTag.removeTag(layerTag);
        }
        sectionTag.removeTag(shortsTag);
    }

    /** Writes the layers that the values need, and returns the packet flag of the layers. */
    int writePacket(PalettizedArray array, ByteBuffer buffer) {
        int[] values = VALUES.get();
        array.copyValues(values);
        byte[] layerBytes = LAYER_BYTES.get();
        int layers = countLayers(values);
        for (int layer = 0; layer < layers; layer++) {
            encodeLayer(values, layer, layerBytes);
            buffer.put(layerBytes, 0, countLayerBytes(layer));
        }
        return oneLayerFlag + layers - 1;
    }

    PalettizedArray readPacket(ByteBuffer buffer, int flag, @Nullable IntFunction<Object> resolver) {
        int[] values = VALUES.get();
        Arrays.fill(values, 0);
        byte[] layerBytes = LAYER_BYTES.get();
        int layers = flag - oneLayerFlag + 1;
        for (int layer = 0; layer < layers; layer++) {
            buffer.get(layerBytes, 0, countLayerBytes(layer));
            decodeLayer(layerBytes, countLayerBytes(layer), layer, values);
        }
        return PalettizedArray.copyOf(values, resolver);
    }

    /** Returns the packet flag of the layers that the values of {@code array} need. */
    public int computeFlag(PalettizedArray array) {
        int[] values = VALUES.get();
        array.copyValues(values);
        return oneLayerFlag + countLayers(values) - 1;
    }

    /** Returns layer {@code layer} of the values of {@code array}, or null when no value reaches the layer. */
    @Nullable
    public byte[] copyLayer(PalettizedArray array, int layer) {
        int[] values = VALUES.get();
        array.copyValues(values);
        if (layer >= countLayers(values)) {
            return null;
        }
        byte[] layerBytes = new byte[countLayerBytes(layer)];
        encodeLayer(values, layer, layerBytes);
        return layerBytes;
    }

    private int countLayers(int[] values) {
        int allBits = 0;
        for (int value : values) {
            allBits |= value;
        }
        int layers = 1;
        int coveredBits = layerBits[0];
        while (layers < layerBits.length && allBits >>> coveredBits != 0) {
            coveredBits += layerBits[layers++];
        }
        return layers;
    }

    private void encodeLayer(int[] values, int layer, byte[] layerBytes) {
        int shift = countBitsBelow(layer);
        int count = countLayerBytes(layer);
        if (layerBits[layer] == Byte.SIZE) {
            for (int i = 0; i < count; i++) {
                layerBytes[i] = (byte) (values[i] >>> shift);
            }
        } else {
            for (int i = 0; i < count; i++) {
                layerBytes[i] = (byte) (values[2 * i] >>> shift & 0xF | (values[2 * i + 1] >>> shift & 0xF) << 4);
            }
        }
    }

    private void decodeLayer(byte[] layerBytes, int count, int layer, int[] values) {
        int shift = countBitsBelow(layer);
        if (layerBits[layer] == Byte.SIZE) {
            for (int i = 0; i < count; i++) {
                values[i] |= (layerBytes[i] & 0xFF) << shift;
            }
        } else {
            for (int i = 0; i < count; i++) {
                int pair = layerBytes[i];
                values[2 * i] |= (pair & 0xF) << shift;
                values[2 * i + 1] |= (pair >> 4 & 0xF) << shift;
            }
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
