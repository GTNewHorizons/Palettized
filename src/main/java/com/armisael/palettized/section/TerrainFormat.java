package com.armisael.palettized.section;

import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants;

import com.armisael.palettized.api.SectionData;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/**
 * Writes the {@link Terrain} of a section as bytes, and reads the bytes back. A section tag has the bytes as
 * {@link #TAG}. Words are little-endian.
 *
 * <pre>
 *     states       the packet form of {@link PalettizedArrayCodec}, with {@link IStateCodec} as the value codec
 *     block light  a byte of 0 to 15 when every block has that value, or 255 and then 2,048 bytes
 *     skylight     the same. A world without sky doesn't have the part
 * </pre>
 */
public final class TerrainFormat {

    public static final String TAG = "Palettized";

    private static final int LIGHT_ARRAY = 255;
    private static final int MAX_BYTES = PalettizedSectionFormat.MAX_SECTION_PACKET_BYTES
        + 2 * (1 + SectionLight.BYTES);
    // a section of air in full skylight reads the same as a missing section
    private static final byte[] EMPTY = createEmpty(SectionLight.getFilledBytes(SectionLight.FULL_SKY));
    private static final byte[] EMPTY_WITHOUT_SKY = createEmpty(null);

    private TerrainFormat() {}

    private static byte[] createEmpty(@Nullable byte[] skyLight) {
        LocalStates states = new LocalStates();
        PalettizedArray<?> air = new PalettizedArray<>(IPalettizedSection.SIZE, states.getValue(0, 0), null);
        return encode(new Terrain<>(air, SectionLight.getFilledBytes(0), skyLight), states);
    }

    static byte[] encode(Terrain<?> terrain, IStateCodec states) {
        int capacity = MAX_BYTES;
        while (true) {
            ByteBuffer buffer = ByteBuffer.allocate(capacity)
                .order(ByteOrder.LITTLE_ENDIAN);
            try {
                PalettizedArrayCodec.writePacket(terrain.states(), states, buffer);
                putLight(terrain.blockLight(), buffer);
                if (terrain.skyLight() != null) {
                    putLight(terrain.skyLight(), buffer);
                }
                return Arrays.copyOf(buffer.array(), buffer.position());
            } catch (BufferOverflowException exception) {
                // `MAX_BYTES` fits a state with one saved value, and a state can have `IStateCodec.MAX_SAVED_VALUES`
                capacity *= 2;
            }
        }
    }

    private static void putLight(byte[] lightBytes, ByteBuffer buffer) {
        int value = SectionLight.findSingleValue(lightBytes);
        if (value >= 0) {
            buffer.put((byte) value);
        } else {
            buffer.put((byte) LIGHT_ARRAY);
            buffer.put(lightBytes);
        }
    }

    /** @throws IllegalArgumentException if the bytes are damaged */
    static <T> Terrain<T> decode(byte[] terrain, IStateCodec states, @Nullable IntFunction<T> resolver) {
        ByteBuffer buffer = ByteBuffer.wrap(terrain)
            .order(ByteOrder.LITTLE_ENDIAN);
        PalettizedArray<T> array = PalettizedArrayCodec.readPacket(buffer, IPalettizedSection.SIZE, states, resolver);
        try {
            byte[] blockLight = getLight(buffer);
            return new Terrain<>(array, blockLight, buffer.hasRemaining() ? getLight(buffer) : null);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException(
                "Terrain of " + terrain.length + " bytes ends early (expected whole light layers)",
                exception);
        }
    }

    private static byte[] getLight(ByteBuffer buffer) {
        int value = buffer.get() & 0xFF;
        if (value <= SectionLight.MAX_VALUE) {
            return SectionLight.getFilledBytes(value);
        }
        if (value != LIGHT_ARRAY) {
            throw new IllegalArgumentException("Light value " + value + " (expected 0 to 15, or 255)");
        }
        byte[] lightBytes = new byte[SectionLight.BYTES];
        buffer.get(lightBytes);
        return lightBytes;
    }

    /** Returns whether a chunk without the section reads the same as a chunk with this terrain. */
    public static boolean isEmpty(byte[] terrain) {
        return Arrays.equals(terrain, EMPTY) || Arrays.equals(terrain, EMPTY_WITHOUT_SKY);
    }

    /** Returns the terrain of a section of air. Callers only read the bytes. */
    public static byte[] getEmpty() {
        return EMPTY;
    }

    public static boolean hasTerrain(NBTTagCompound sectionTag) {
        return sectionTag.hasKey(TAG, Constants.NBT.TAG_BYTE_ARRAY);
    }

    /**
     * Returns the terrain of a section tag. A section of a region file has its blocks in vanilla's or EndlessIDs' tags,
     * and its light in vanilla's tags.
     */
    public static byte[] readSectionTag(NBTTagCompound sectionTag) {
        if (hasTerrain(sectionTag)) {
            return sectionTag.getByteArray(TAG);
        }
        LocalStates states = createStates();
        return encode(
            new Terrain<>(
                EndlessIdsFormat.readStates(sectionTag, states),
                SectionLight.readTag(sectionTag, LightLayer.BLOCK),
                SectionLight.readTag(sectionTag, LightLayer.SKY)),
            states);
    }

    /** Removes each tag that {@link #readSectionTag} reads. */
    public static void removeTags(NBTTagCompound sectionTag) {
        sectionTag.removeTag(TAG);
        EndlessIdsFormat.BLOCK_IDS.removeNbt(sectionTag);
        EndlessIdsFormat.METADATA.removeNbt(sectionTag);
        for (LightLayer layer : LightLayer.values()) {
            sectionTag.removeTag(layer.getTag());
        }
    }

    /** @throws IllegalArgumentException if the terrain is damaged */
    public static int[] readBlockIds(NBTTagCompound sectionTag) {
        return readStateParts(sectionTag, LocalStates::getBlockId);
    }

    /** @throws IllegalArgumentException if the terrain is damaged */
    public static int[] readMetadata(NBTTagCompound sectionTag) {
        return readStateParts(sectionTag, LocalStates::getMetadata);
    }

    /** @throws IllegalArgumentException if the terrain is damaged */
    public static SectionData readSectionData(NBTTagCompound sectionTag) {
        LocalStates states = createStates();
        Terrain<?> terrain = decode(sectionTag.getByteArray(TAG), states, null);
        int[] values = new int[IPalettizedSection.SIZE];
        terrain.states()
            .copyValues(values);
        byte[] skyLight = terrain.skyLight();
        return new SectionData(
            readParts(states, values, LocalStates::getBlockId),
            readParts(states, values, LocalStates::getMetadata),
            // sections share the array of a one-value layer. Copy the array, so a caller can change it
            terrain.blockLight()
                .clone(),
            skyLight != null ? skyLight.clone() : null);
    }

    private static int[] readStateParts(NBTTagCompound sectionTag, StatePart part) {
        LocalStates states = createStates();
        int[] values = new int[IPalettizedSection.SIZE];
        decode(sectionTag.getByteArray(TAG), states, null).states()
            .copyValues(values);
        return readParts(states, values, part);
    }

    private static int[] readParts(LocalStates states, int[] values, StatePart part) {
        int[] parts = new int[values.length];
        for (int i = 0; i < parts.length; i++) {
            parts[i] = part.get(states, values[i]);
        }
        return parts;
    }

    // an index past the palette reads as the value 0. Air gets the value 0 first
    private static LocalStates createStates() {
        LocalStates states = new LocalStates();
        states.getValue(0, 0);
        return states;
    }

    private interface StatePart {

        int get(LocalStates states, int value);
    }
}
