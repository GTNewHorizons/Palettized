package com.gtnewhorizons.palettized.section;

import java.nio.ByteBuffer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;
import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.biome.BiomeLayout;
import com.gtnewhorizons.palettized.state.BlockState;
import com.gtnewhorizons.palettized.state.BlockStates;

/**
 * Reads and writes the state palette of a section in Palettized's saves and packets, through
 * {@link PalettizedArrayCodec} with {@link StateCodec} as the value codec. A section tag holds the codec's int array as
 * {@link #TAG}.
 */
public final class PalettizedFormat {

    public static final String TAG = "Palettized";
    // a change to the layout of `PalettizedArrayCodec` or to the palette values of `StateCodec` changes this version
    public static final int LAYOUT_VERSION = 3;

    // a palette value takes a 4-byte block ID VarInt, a 3-byte metadata VarInt, and a 1-byte stored property count
    public static final int MAX_SECTION_PACKET_BYTES = PalettizedArrayCodec
        .countMaxPacketBytes(PalettizedSection.SIZE, 4 + 3 + 1);

    private PalettizedFormat() {}

    public static boolean hasPalette(NBTTagCompound sectionTag) {
        return sectionTag.hasKey(TAG);
    }

    public static void writeNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        PalettizedSection palettized = (PalettizedSection) section;
        palettized.palettized$narrowChangedStates();
        sectionTag.setIntArray(
            TAG,
            PalettizedArrayCodec.writeInts(palettized.palettized$getStates(), RuntimeStates.INSTANCE));
        palettized.palettized$narrowBiomes();
        PalettizedArray<?> biomes = palettized.palettized$getBiomes();
        if (biomes != null) {
            BiomeLayout.SECTION.writeNbt(biomes, sectionTag);
        }
    }

    /** Reads the palette of a section. A damaged tag leaves the section's blocks as air, and logs the section. */
    public static void readNbt(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        try {
            PalettizedArray<BlockState> states = PalettizedArrayCodec.readInts(
                sectionTag.getIntArray(TAG),
                PalettizedSection.SIZE,
                RuntimeStates.INSTANCE,
                BlockStates::getStateById);
            ((PalettizedSection) section).palettized$setStates(states);
            if (BiomeLayout.SECTION.hasNbt(sectionTag)) {
                ((PalettizedSection) section).palettized$setBiomes(BiomeLayout.SECTION.readNbt(sectionTag));
            }
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.error(
                "section.damaged chunkX={} chunkZ={} sectionY={}",
                chunk.xPosition,
                chunk.zPosition,
                section.getYLocation() >> 4,
                exception);
        }
    }

    /** Rewrites a section tag in EndlessIDs' format into a palette. The section's other tags stay as they are. */
    public static void convertEndlessIdsNbt(NBTTagCompound sectionTag) {
        int[] values = new int[PalettizedSection.SIZE];
        int[] metadata = new int[PalettizedSection.SIZE];
        EndlessIdsFormat.BLOCK_IDS.readValues(sectionTag, values);
        EndlessIdsFormat.METADATA.readValues(sectionTag, metadata);
        LocalStates states = new LocalStates();
        for (int i = 0; i < values.length; i++) {
            values[i] = states.getValue(values[i], metadata[i]);
        }
        EndlessIdsFormat.BLOCK_IDS.removeNbt(sectionTag);
        EndlessIdsFormat.METADATA.removeNbt(sectionTag);
        sectionTag.setIntArray(TAG, PalettizedArrayCodec.writeInts(PalettizedArray.copyOf(values, null), states));
    }

    /** @throws IllegalArgumentException if the tag is damaged or of another layout version */
    public static int[] readBlockIds(NBTTagCompound sectionTag) {
        int[] blockIds = new int[PalettizedSection.SIZE];
        LocalStates states = readLocalStates(sectionTag, blockIds);
        for (int i = 0; i < blockIds.length; i++) {
            blockIds[i] = states.getBlockId(blockIds[i]);
        }
        return blockIds;
    }

    /** @throws IllegalArgumentException if the tag is damaged or of another layout version */
    public static int[] readMetadata(NBTTagCompound sectionTag) {
        int[] metadata = new int[PalettizedSection.SIZE];
        LocalStates states = readLocalStates(sectionTag, metadata);
        for (int i = 0; i < metadata.length; i++) {
            metadata[i] = states.getMetadata(metadata[i]);
        }
        return metadata;
    }

    /** Overwrites {@code values} with the {@link LocalStates} value of each entry, and returns those states. */
    private static LocalStates readLocalStates(NBTTagCompound sectionTag, int[] values) {
        LocalStates states = new LocalStates();
        // an index past the palette reads as the value 0. Air gets the value 0 first
        states.getValue(0, 0);
        PalettizedArrayCodec.readInts(sectionTag.getIntArray(TAG), PalettizedSection.SIZE, states, null)
            .copyValues(values);
        return states;
    }

    public static void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        PalettizedArray<BlockState> states = ((PalettizedSection) from).palettized$getStates()
            .copy();
        ((PalettizedSection) to).palettized$setStates(states);
        PalettizedArray<?> biomes = ((PalettizedSection) from).palettized$getBiomes();
        ((PalettizedSection) to).palettized$setBiomes(biomes != null ? BiomeLayout.SECTION.copy(biomes) : null);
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
            .writePacket(((PalettizedSection) section).palettized$getStates(), RuntimeStates.INSTANCE, buffer);
    }

    public static void readSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedArray<BlockState> states = PalettizedArrayCodec
            .readPacket(buffer, PalettizedSection.SIZE, RuntimeStates.INSTANCE, BlockStates::getStateById);
        ((PalettizedSection) section).palettized$setStates(states);
    }
}
