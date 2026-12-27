package com.armisael.palettized.section;

import java.nio.ByteBuffer;
import java.util.Arrays;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Reads and writes section light. Packets and the saves before the Palettized files have vanilla's layout, and
 * {@link TerrainFormat} has the layout of the Palettized files. A layer of one value doesn't have an array in memory.
 */
public final class SectionLight {

    public static final int BYTES = IPalettizedSection.SIZE / 2;
    public static final int MAX_SECTION_PACKET_BYTES = 2 * BYTES;
    static final int MAX_VALUE = 15;
    private static final int DEPTH_BITS = 4;
    static final int FULL_SKY = MAX_VALUE;
    // the sky layer of a section in a world without sky
    public static final int NO_SKY = -1;

    // the bytes of a one-value layer, by value. Callers only read these arrays
    private static final byte[][] FILLED = createFilled();

    private SectionLight() {}

    private static byte[][] createFilled() {
        final int VALUES = 16;
        byte[][] filled = new byte[VALUES][BYTES];
        for (int value = 0; value < VALUES; value++) {
            Arrays.fill(filled[value], (byte) (value | value << 4));
        }
        return filled;
    }

    /** Returns a new array whose entries all have {@code value}. */
    public static NibbleArray expand(int value) {
        return new NibbleArray(FILLED[value].clone(), DEPTH_BITS);
    }

    public static NibbleArray copy(NibbleArray array) {
        return new NibbleArray(array.data.clone(), DEPTH_BITS);
    }

    /** Returns the bytes of a layer of one value, which callers don't write into. */
    public static byte[] getFilledBytes(int value) {
        return FILLED[value];
    }

    /** Returns the value of every entry of {@code lightBytes}, or -1 when the entries differ. */
    public static int findSingleValue(byte[] lightBytes) {
        byte first = lightBytes[0];
        if ((first & 15) != (first >> 4 & 15)) {
            return -1;
        }
        for (byte lightByte : lightBytes) {
            if (lightByte != first) {
                return -1;
            }
        }
        return first & 15;
    }

    /** Returns the bytes of the layer in vanilla's tag. A missing or short tag reads as dark. */
    static byte[] readTag(NBTTagCompound sectionTag, LightLayer layer) {
        byte[] lightBytes = sectionTag.getByteArray(layer.getTag());
        return lightBytes.length == BYTES ? lightBytes : FILLED[0];
    }

    static void setTerrainLight(Chunk chunk, ExtendedBlockStorage section, Terrain<?> terrain) {
        IPalettizedSection palettized = (IPalettizedSection) section;
        palettized.palettized$setLightBytes(LightLayer.BLOCK, terrain.blockLight());
        if (hasSky(chunk)) {
            byte[] skyBytes = terrain.skyLight();
            palettized.palettized$setLightBytes(LightLayer.SKY, skyBytes != null ? skyBytes : FILLED[0]);
        }
    }

    public static void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        for (LightLayer layer : LightLayer.values()) {
            byte[] lightBytes = ((IPalettizedSection) from).palettized$getLightBytes(layer);
            if (lightBytes != null) {
                ((IPalettizedSection) to).palettized$setLightBytes(layer, lightBytes.clone());
            }
        }
    }

    public static void writeChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                writeSectionPacket(chunk, sections[i], buffer);
            }
        }
    }

    public static void readChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                readSectionPacket(chunk, sections[i], buffer);
            }
        }
    }

    public static void writeSectionPacket(Chunk chunk, ExtendedBlockStorage section, ByteBuffer buffer) {
        IPalettizedSection palettized = (IPalettizedSection) section;
        buffer.put(palettized.palettized$getLightBytes(LightLayer.BLOCK));
        if (hasSky(chunk)) {
            byte[] skyBytes = palettized.palettized$getLightBytes(LightLayer.SKY);
            buffer.put(skyBytes != null ? skyBytes : FILLED[0]);
        }
    }

    public static void readSectionPacket(Chunk chunk, ExtendedBlockStorage section, ByteBuffer buffer) {
        readLayerPacket(section, buffer, LightLayer.BLOCK);
        if (hasSky(chunk)) {
            readLayerPacket(section, buffer, LightLayer.SKY);
        }
    }

    private static void readLayerPacket(ExtendedBlockStorage section, ByteBuffer buffer, LightLayer layer) {
        byte[] lightBytes = new byte[BYTES];
        buffer.get(lightBytes);
        ((IPalettizedSection) section).palettized$setLightBytes(layer, lightBytes);
    }

    private static boolean hasSky(Chunk chunk) {
        return !chunk.worldObj.provider.hasNoSky;
    }
}
