package com.gtnewhorizons.palettized.section;

import java.nio.ByteBuffer;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.palette.PalettizedArray;

/**
 * Reads and writes the palettes of a section in Palettized's saves and packets. A section tag holds one int array,
 * {@link #TAG}, with these parts in order:
 *
 * <pre>
 *     layout version     {@link #LAYOUT_VERSION}
 *     block IDs          bits, palette length, palette values, counts length, counts
 *     metadata           bits, palette length, palette values
 *     block ID words     two ints per long word, low half first
 *     metadata words     two ints per long word, low half first
 * </pre>
 *
 * The counts are the number of entries with each block ID palette value. A palette length of 0 stands for words that
 * store the values themselves, and a counts length of 0 for no counts. An array of 0 bits has no words. A compound of
 * named tags would repeat its tag names in every section, and the names cost bytes after zlib.
 *
 * <p>
 * A packet has the block IDs and metadata of each section. The client counts the blocks of a section when the packet
 * arrives. In a packet, the bits are a byte, the palette is a VarInt length and VarInts, and the words are ints.
 */
public final class PalettizedFormat {

    public static final String TAG = "Palettized";
    public static final int LAYOUT_VERSION = 1;

    // the parts of a section's packet at their largest. Block IDs reach 32 bits and metadata 16, and both then have no
    // palette. A VarInt of a value up to 2^32 takes 5 bytes
    private static final int MAX_BLOCK_ID_PACKET_BYTES = 1 + 5 + PalettizedSection.SIZE * Integer.BYTES;
    private static final int MAX_METADATA_PACKET_BYTES = 1 + 5 + PalettizedSection.SIZE * Short.BYTES;
    public static final int MAX_SECTION_PACKET_BYTES = MAX_BLOCK_ID_PACKET_BYTES + MAX_METADATA_PACKET_BYTES;

    private PalettizedFormat() {}

    public static boolean hasPalettes(NBTTagCompound sectionTag) {
        return sectionTag.hasKey(TAG);
    }

    public static void writeNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        PalettizedSection palettized = (PalettizedSection) section;
        sectionTag
            .setIntArray(TAG, writeInts(palettized.palettized$getBlockIds(), palettized.palettized$getMetadata()));
    }

    /** Reads the palettes of a section. A damaged tag leaves the section's blocks as air, and logs the section. */
    public static void readNbt(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        try {
            SectionPalettes palettes = readInts(sectionTag.getIntArray(TAG), BlockIds::resolveBlock);
            PalettizedSection palettized = (PalettizedSection) section;
            palettized.palettized$setBlockIds(palettes.blockIds, matchCounts(palettes.blockIds, palettes.counts));
            palettized.palettized$setMetadata(palettes.metadata);
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.error(
                "section.damaged chunkX={} chunkZ={} sectionY={}",
                chunk.xPosition,
                chunk.zPosition,
                section.getYLocation() >> 4,
                exception);
        }
    }

    /** Rewrites a section tag in EndlessIDs' format into palettes. The section's other tags stay as they are. */
    public static void convertEndlessIdsNbt(NBTTagCompound sectionTag) {
        PalettizedArray blockIds = EndlessIdsFormat.BLOCK_IDS.readNbt(sectionTag, null);
        PalettizedArray metadata = EndlessIdsFormat.METADATA.readNbt(sectionTag, null);
        EndlessIdsFormat.BLOCK_IDS.removeNbt(sectionTag);
        EndlessIdsFormat.METADATA.removeNbt(sectionTag);
        sectionTag.setIntArray(TAG, writeInts(blockIds, metadata));
    }

    public static void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        PalettizedSection source = (PalettizedSection) from;
        PalettizedSection target = (PalettizedSection) to;
        PalettizedArray blockIds = source.palettized$getBlockIds()
            .copy();
        target.palettized$setBlockIds(blockIds, blockIds.countPaletteValues());
        target.palettized$setMetadata(
            source.palettized$getMetadata()
                .copy());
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
        PalettizedSection palettized = (PalettizedSection) section;
        writePacketArray(palettized.palettized$getBlockIds(), buffer);
        writePacketArray(palettized.palettized$getMetadata(), buffer);
    }

    public static void readSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedArray blockIds = readPacketArray(buffer, BlockIds::resolveBlock);
        PalettizedArray metadata = readPacketArray(buffer, null);
        PalettizedSection palettized = (PalettizedSection) section;
        palettized.palettized$setBlockIds(blockIds, blockIds.countPaletteValues());
        palettized.palettized$setMetadata(metadata);
    }

    static int[] writeInts(PalettizedArray blockIds, PalettizedArray metadata) {
        int[] blockIdPalette = orEmpty(blockIds.copyPalette());
        int[] counts = orEmpty(blockIds.countPaletteValues());
        int[] metadataPalette = orEmpty(metadata.copyPalette());
        int[] blockIdWords = blockIds.copyWordHalves();
        int[] metadataWords = metadata.copyWordHalves();
        int[] ints = new int[1 + 2
            + blockIdPalette.length
            + 1
            + counts.length
            + 2
            + metadataPalette.length
            + blockIdWords.length
            + metadataWords.length];
        int position = 0;
        ints[position++] = LAYOUT_VERSION;
        ints[position++] = blockIds.getBits();
        position = putWithLength(blockIdPalette, ints, position);
        position = putWithLength(counts, ints, position);
        ints[position++] = metadata.getBits();
        position = putWithLength(metadataPalette, ints, position);
        System.arraycopy(blockIdWords, 0, ints, position, blockIdWords.length);
        System.arraycopy(metadataWords, 0, ints, position + blockIdWords.length, metadataWords.length);
        return ints;
    }

    /** @throws IllegalArgumentException if the ints are damaged or of another layout version */
    static SectionPalettes readInts(int[] ints, @Nullable IntFunction<Object> blockIdResolver) {
        IntReader reader = new IntReader(ints);
        int version = reader.next();
        if (version != LAYOUT_VERSION) {
            throw new IllegalArgumentException("Layout version " + version + " (expected " + LAYOUT_VERSION + ")");
        }
        int blockIdBits = reader.next();
        int[] blockIdPalette = reader.nextWithLength();
        int[] counts = reader.nextWithLength();
        int metadataBits = reader.next();
        int[] metadataPalette = reader.nextWithLength();
        int[] blockIdWords = reader.next(countWordHalves(blockIdBits));
        int[] metadataWords = reader.next(countWordHalves(metadataBits));
        PalettizedArray blockIds = PalettizedArray
            .restore(PalettizedSection.SIZE, blockIdBits, blockIdPalette, blockIdWords, blockIdResolver);
        PalettizedArray metadata = PalettizedArray
            .restore(PalettizedSection.SIZE, metadataBits, metadataPalette, metadataWords, null);
        return new SectionPalettes(blockIds, metadata, counts);
    }

    private static int[] orEmpty(@Nullable int[] values) {
        return values == null ? new int[0] : values;
    }

    private static int putWithLength(int[] values, int[] ints, int position) {
        ints[position] = values.length;
        System.arraycopy(values, 0, ints, position + 1, values.length);
        return position + 1 + values.length;
    }

    /** @throws IllegalArgumentException if {@code bits} is negative or over 32 */
    private static int countWordHalves(int bits) {
        if (bits < 0 || bits > Integer.SIZE) {
            throw new IllegalArgumentException("Bits " + bits + " (expected 0 to 32)");
        }
        return bits == 0 ? 0 : 2 * PalettizedArray.countWords(PalettizedSection.SIZE, bits);
    }

    static void writePacketArray(PalettizedArray array, ByteBuffer buffer) {
        buffer.put((byte) array.getBits());
        writeVarInts(array.copyPalette(), buffer);
        array.putWordHalves(buffer);
    }

    static PalettizedArray readPacketArray(ByteBuffer buffer, @Nullable IntFunction<Object> resolver) {
        int bits = buffer.get();
        int[] palette = readVarInts(buffer);
        int[] halves = new int[bits == 0 ? 0 : 2 * PalettizedArray.countWords(PalettizedSection.SIZE, bits)];
        buffer.asIntBuffer()
            .get(halves);
        buffer.position(buffer.position() + halves.length * Integer.BYTES);
        return PalettizedArray.restore(PalettizedSection.SIZE, bits, palette, halves, resolver);
    }

    // counts of another palette size are from a damaged save, and the section counts its blocks
    @Nullable
    private static int[] matchCounts(PalettizedArray blockIds, @Nullable int[] counts) {
        return counts != null && counts.length == blockIds.getPaletteSize() ? counts : null;
    }

    // a length of 0 stands for null
    private static void writeVarInts(@Nullable int[] values, ByteBuffer buffer) {
        if (values == null) {
            writeVarInt(0, buffer);
            return;
        }
        writeVarInt(values.length, buffer);
        for (int value : values) {
            writeVarInt(value, buffer);
        }
    }

    @Nullable
    private static int[] readVarInts(ByteBuffer buffer) {
        int length = readVarInt(buffer);
        if (length == 0) {
            return null;
        }
        int[] values = new int[length];
        for (int i = 0; i < length; i++) {
            values[i] = readVarInt(buffer);
        }
        return values;
    }

    private static void writeVarInt(int value, ByteBuffer buffer) {
        while ((value & ~0x7F) != 0) {
            buffer.put((byte) (value & 0x7F | 0x80));
            value >>>= 7;
        }
        buffer.put((byte) value);
    }

    private static int readVarInt(ByteBuffer buffer) {
        final int MAX_SHIFT = 28;
        int value = 0;
        for (int shift = 0;; shift += 7) {
            byte part = buffer.get();
            value |= (part & 0x7F) << shift;
            if ((part & 0x80) == 0) {
                return value;
            }
            if (shift >= MAX_SHIFT) {
                throw new IllegalArgumentException("A VarInt longer than 5 bytes (expected at most 5)");
            }
        }
    }

    /** The palettes and block ID palette counts of a section, as {@link #readInts} reads them. */
    static final class SectionPalettes {

        final PalettizedArray blockIds;
        final PalettizedArray metadata;
        // null where the save doesn't have counts
        @Nullable
        final int[] counts;

        SectionPalettes(PalettizedArray blockIds, PalettizedArray metadata, @Nullable int[] counts) {
            this.blockIds = blockIds;
            this.metadata = metadata;
            this.counts = counts;
        }
    }

    /** Reads the ints of a section tag in order, and rejects a read past the end. */
    private static final class IntReader {

        private final int[] ints;
        private int position;

        IntReader(int[] ints) {
            this.ints = ints;
        }

        int next() {
            return next(1)[0];
        }

        // a length of 0 stands for null
        @Nullable
        int[] nextWithLength() {
            int length = next();
            return length == 0 ? null : next(length);
        }

        /** @throws IllegalArgumentException if {@code count} is negative or reaches past the end */
        int[] next(int count) {
            if (count < 0 || count > ints.length - position) {
                throw new IllegalArgumentException(
                    "A read of " + count
                        + " ints at "
                        + position
                        + " of "
                        + ints.length
                        + " (expected the parts of the layout to fit in the tag)");
            }
            int[] read = new int[count];
            System.arraycopy(ints, position, read, 0, count);
            position += count;
            return read;
        }
    }
}
