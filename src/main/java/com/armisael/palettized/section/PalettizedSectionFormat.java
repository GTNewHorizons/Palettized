package com.armisael.palettized.section;

import java.nio.ByteBuffer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.state.StateStorage;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/**
 * Moves the states of a section into Palettized's saves and packets, and back. A save has the states in the section's
 * terrain ({@link TerrainFormat}), and a packet has them through {@link PalettizedArrayCodec} with {@link IStateCodec}
 * as the value codec.
 */
public final class PalettizedSectionFormat {

    // a palette value takes a 4-byte block ID VarInt, a 3-byte metadata VarInt, and a 5-byte VarInt of the saved values
    public static final int MAX_SECTION_PACKET_BYTES = PalettizedArrayCodec
        .countMaxPacketBytes(IPalettizedSection.SIZE, 4 + 3 + 5);

    private PalettizedSectionFormat() {}

    /** Puts the section's terrain into the section tag, without a copy of the section's arrays. */
    public static void writeNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        Terrain<BlockState> terrain = ((IPalettizedSection) section).palettized$takeSnapshot();
        sectionTag.setTag(TerrainFormat.TAG, new TerrainTag(terrain));
    }

    /** Reads the terrain of a section. A damaged tag leaves the section's blocks as air, and logs the section. */
    public static void readNbt(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        try {
            Terrain<BlockState> terrain = TerrainFormat
                .decode(TerrainFormat.readSectionTag(sectionTag), RuntimeStates.INSTANCE, StateStorage::getStateById);
            ((IPalettizedSection) section).palettized$setStates(terrain.states());
            SectionLight.setTerrainLight(chunk, section, terrain);
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.error(
                "section.damaged chunkX={} chunkZ={} sectionY={}",
                chunk.xPosition,
                chunk.zPosition,
                section.getYLocation() >> 4,
                exception);
        }
    }

    public static void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        PalettizedArray<BlockState> states = ((IPalettizedSection) from).palettized$getStates()
            .copy();
        ((IPalettizedSection) to).palettized$setStates(states);
    }

    public static void writeChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                writeSectionPacket(sections[i], buffer);
            }
        }
    }

    public static void readChunkPacket(Chunk chunk, int sectionMask, ByteBuffer buffer) {
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int i = 0; i < sections.length; i++) {
            if ((sectionMask & 1 << i) != 0 && sections[i] != null) {
                readSectionPacket(sections[i], buffer);
            }
        }
    }

    public static void writeSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedArrayCodec
            .writePacket(((IPalettizedSection) section).palettized$getStates(), PacketStates.INSTANCE, buffer);
    }

    public static void readSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedArray<BlockState> states = PalettizedArrayCodec
            .readPacket(buffer, IPalettizedSection.SIZE, PacketStates.INSTANCE, StateStorage::getStateById);
        ((IPalettizedSection) section).palettized$setStates(states);
    }
}
