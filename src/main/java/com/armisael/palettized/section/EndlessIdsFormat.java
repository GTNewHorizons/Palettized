package com.armisael.palettized.section;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.function.ToIntFunction;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.armisael.palettized.state.StateStorage;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/**
 * Reads the block IDs or the metadata of a section from EndlessIDs' saves, and reads and writes them in its packets.
 * A read into a section replaces one of the two, and keeps the other.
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
        BlockState::getBlockId),
    METADATA(new String[] { "Data", "Data1High", "Data2" }, new int[] { 4, 4, 8 }, "Data16", 1,
        BlockState::getMetadata);

    // one buffer per thread, because the server writes packets while the client reads them
    private static final ThreadLocal<int[]> VALUES = ThreadLocal.withInitial(() -> new int[IPalettizedSection.SIZE]);
    private static final ThreadLocal<byte[]> LAYER_BYTES = ThreadLocal
        .withInitial(() -> new byte[IPalettizedSection.SIZE]);

    private final String[] layerTags;
    private final int[] layerBits;
    // NotEnoughIDs saves one array of 16-bit values under this tag
    private final String shortsTag;
    private final int oneLayerFlag;
    private final ToIntFunction<BlockState> component;

    EndlessIdsFormat(String[] layerTags, int[] layerBits, String shortsTag, int oneLayerFlag,
        ToIntFunction<BlockState> component) {
        this.layerTags = layerTags;
        this.layerBits = layerBits;
        this.shortsTag = shortsTag;
        this.oneLayerFlag = oneLayerFlag;
        this.component = component;
    }

    /** Returns the values that {@code states} gives the blocks of a section saved in EndlessIDs' format. */
    static PalettizedArray<?> readStates(NBTTagCompound sectionTag, IStateCodec states) {
        int[] values = new int[IPalettizedSection.SIZE];
        int[] metadata = new int[IPalettizedSection.SIZE];
        BLOCK_IDS.readValues(sectionTag, values);
        METADATA.readValues(sectionTag, metadata);
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getValue(values[i], metadata[i], IStateCodec.NO_SAVED_NUMBERS);
        }
        return PalettizedArray.copyOf(values, null);
    }

    public void writeSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        int[] values = VALUES.get();
        copyStateValues(((IPalettizedSection) section).palettized$getStates(), values);
        writePacket(values, buffer);
    }

    public void readSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        int[] values = VALUES.get();
        readPacket(buffer, buffer.get(), values);
        replaceValues((IPalettizedSection) section, values);
    }

    public void readChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        int[] values = VALUES.get();
        int flags = buffer.getInt();
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                readPacket(buffer, flags >>> i * 2 & 0b11, values);
                replaceValues((IPalettizedSection) sections[i], values);
            }
        }
    }

    public void readNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        int[] values = VALUES.get();
        readValues(sectionTag, values);
        replaceValues((IPalettizedSection) section, values);
    }

    /** Can overwrite {@code values}. */
    private void replaceValues(IPalettizedSection section, int[] values) {
        EndlessIdsFormat other = this == BLOCK_IDS ? METADATA : BLOCK_IDS;
        int[] otherValues = new int[IPalettizedSection.SIZE];
        other.copyStateValues(section.palettized$getStates(), otherValues);
        section.palettized$setStates(
            this == BLOCK_IDS ? joinStates(values, otherValues) : joinStates(otherValues, values));
    }

    /** Overwrites {@code values} with the block ID or the metadata of each entry of {@code states}. */
    private void copyStateValues(PalettizedArray<?> states, int[] values) {
        states.copyValues(values);
        int previousStateId = -1;
        int previousValue = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] != previousStateId) {
                previousStateId = values[i];
                previousValue = component.applyAsInt(StateStorage.getStateById(previousStateId));
            }
            values[i] = previousValue;
        }
    }

    /** Overwrites {@code blockIds} with the state IDs. */
    private static PalettizedArray<BlockState> joinStates(int[] blockIds, int[] metadata) {
        int previousBlockId = -1;
        int previousMetadata = -1;
        int stateId = 0;
        for (int i = 0; i < blockIds.length; i++) {
            if (blockIds[i] != previousBlockId || metadata[i] != previousMetadata) {
                previousBlockId = blockIds[i];
                previousMetadata = metadata[i];
                stateId = BlockStates.getState(previousBlockId, previousMetadata)
                    .getStorageId();
            }
            blockIds[i] = stateId;
        }
        return PalettizedArray.copyOf(blockIds, StateStorage::getStateById);
    }

    // EndlessIDs' block ID manager and metadata manager each copy one part of a section. A state has both parts, so
    // each manager copies the section's whole `PalettizedArray`. A section read in EndlessIDs' format has default saved
    // values. An entry of `to` keeps the old state when the block and the metadata stay the same
    public static void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        IPalettizedSection target = (IPalettizedSection) to;
        PalettizedArray<BlockState> oldStates = target.palettized$getStates();
        PalettizedSectionFormat.copySection(from, to);
        for (int index = 0; index < IPalettizedSection.SIZE; index++) {
            BlockState oldState = oldStates.getObject(index);
            if (!oldState.getDefinition()
                .hasSavedProperties()) {
                continue;
            }
            int x = index & 15;
            int y = index >> 8;
            int z = index >> 4 & 15;
            BlockState newState = target.palettized$getState(x, y, z);
            boolean isSameBlock = newState.getBlock() == oldState.getBlock()
                && newState.getMetadata() == oldState.getMetadata();
            if (isSameBlock && newState != oldState) {
                target.palettized$setState(x, y, z, oldState);
            }
        }
    }

    /** Overwrites {@code values} with the values of the section tag. */
    void readValues(NBTTagCompound sectionTag, int[] values) {
        Arrays.fill(values, 0);
        if (sectionTag.hasKey(shortsTag)) {
            ShortBuffer shorts = ByteBuffer.wrap(sectionTag.getByteArray(shortsTag))
                .asShortBuffer();
            for (int i = 0; i < values.length && i < shorts.limit(); i++) {
                values[i] = shorts.get(i) & 0xFFFF;
            }
            return;
        }
        for (int layer = 0; layer < layerTags.length; layer++) {
            // a missing tag is a layer that no value of the section reaches
            if (sectionTag.hasKey(layerTags[layer])) {
                byte[] layerBytes = sectionTag.getByteArray(layerTags[layer]);
                decodeLayer(layerBytes, Math.min(layerBytes.length, countLayerBytes(layer)), layer, values);
            }
        }
    }

    void removeNbt(NBTTagCompound sectionTag) {
        for (String layerTag : layerTags) {
            sectionTag.removeTag(layerTag);
        }
        sectionTag.removeTag(shortsTag);
    }

    void writePacket(int[] values, ByteBuffer buffer) {
        byte[] layerBytes = LAYER_BYTES.get();
        int layers = countLayers(values);
        buffer.put((byte) (oneLayerFlag + layers - 1));
        for (int layer = 0; layer < layers; layer++) {
            encodeLayer(values, layer, layerBytes);
            buffer.put(layerBytes, 0, countLayerBytes(layer));
        }
    }

    /** Overwrites {@code values} with the values of the packet's next layers. */
    void readPacket(ByteBuffer buffer, int flag, int[] values) {
        Arrays.fill(values, 0);
        byte[] layerBytes = LAYER_BYTES.get();
        int layers = flag - oneLayerFlag + 1;
        for (int layer = 0; layer < layers; layer++) {
            buffer.get(layerBytes, 0, countLayerBytes(layer));
            decodeLayer(layerBytes, countLayerBytes(layer), layer, values);
        }
    }

    /** Returns the packet flag of the layers that the entries of {@code states} need. */
    public int computeFlag(PalettizedArray<?> states) {
        int[] values = VALUES.get();
        copyStateValues(states, values);
        return oneLayerFlag + countLayers(values) - 1;
    }

    /** Returns layer {@code layer} of the entries of {@code states}, or null when no entry reaches the layer. */
    @Nullable
    public byte[] copyLayer(PalettizedArray<?> states, int layer) {
        int[] values = VALUES.get();
        copyStateValues(states, values);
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
        return IPalettizedSection.SIZE * layerBits[layer] / Byte.SIZE;
    }
}
