package com.gtnewhorizons.palettized.section;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.palette.PalettizedArray;
import com.gtnewhorizons.palettized.state.BlockStates;

/**
 * Reads and writes the state palette of a section in Palettized's saves and packets. A section tag holds one int
 * array, {@link #TAG}, with these parts in order:
 *
 * <pre>
 *     layout version     {@link #LAYOUT_VERSION}
 *     bits               0, 1, 2, 4 or 8, or 16 past 256 palette entries
 *     palette            length, then the block ID, metadata and stored property count of each entry
 *     counts             length, then the number of entries with each palette entry
 *     words              two ints per long word, low half first
 * </pre>
 *
 * Each word holds the palette indices of its entries. An array of 0 bits has no words, and a counts length of 0 stands
 * for no counts. A save of this layout version has no stored properties, so every stored property count is 0. A
 * compound of named tags would repeat its tag names in every section, and the names cost bytes after zlib.
 *
 * <p>
 * A packet has the same parts without the version and the counts. The client counts the blocks of a section when the
 * packet arrives. In a packet, the bits are a byte, the palette length and entries are VarInts, and the words are
 * ints.
 */
public final class PalettizedFormat {

    public static final String TAG = "Palettized";
    public static final int LAYOUT_VERSION = 2;

    // the bytes of a section's packet at its largest. The palette has an entry for each block, and an entry takes a
    // 4-byte block ID VarInt, a 3-byte metadata VarInt and a 1-byte count. Each index takes 16 bits
    public static final int MAX_SECTION_PACKET_BYTES = 1 + 5
        + PalettizedSection.SIZE * (4 + 3 + 1)
        + PalettizedSection.SIZE * Short.BYTES;

    private static final int MAX_PALETTE_SIZE = 256;
    private static final int DIRECT_INDEX_BITS = 16;

    private PalettizedFormat() {}

    public static boolean hasPalettes(NBTTagCompound sectionTag) {
        return sectionTag.hasKey(TAG);
    }

    public static void writeNbt(ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        PalettizedSection palettized = (PalettizedSection) section;
        sectionTag.setIntArray(TAG, writeInts(palettized.palettized$getStates(), RuntimeStates.INSTANCE));
    }

    /** Reads the palette of a section. A damaged tag leaves the section's blocks as air, and logs the section. */
    public static void readNbt(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        try {
            ReadStates read = readInts(sectionTag.getIntArray(TAG), RuntimeStates.INSTANCE, BlockStates::getStateById);
            ((PalettizedSection) section).palettized$setStates(read.states, matchCounts(read.states, read.counts));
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
        sectionTag.setIntArray(TAG, writeInts(PalettizedArray.copyOf(values, null), states));
    }

    public static void copySection(ExtendedBlockStorage from, ExtendedBlockStorage to) {
        PalettizedArray states = ((PalettizedSection) from).palettized$getStates()
            .copy();
        ((PalettizedSection) to).palettized$setStates(states, states.countPaletteValues());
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
        writePacketStates(((PalettizedSection) section).palettized$getStates(), RuntimeStates.INSTANCE, buffer);
    }

    public static void readSectionPacket(ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedArray states = readPacketStates(buffer, RuntimeStates.INSTANCE, BlockStates::getStateById);
        ((PalettizedSection) section).palettized$setStates(states, states.countPaletteValues());
    }

    static int[] writeInts(PalettizedArray states, StateCodec codec) {
        final int HEADER_INTS = 3;
        final int ENTRY_INTS = 3;
        PackedStates packed = PackedStates.pack(states);
        int[] counts = packed.countEntries();
        int[] words = packed.indices.copyWordHalves();
        int[] ints = new int[HEADER_INTS + ENTRY_INTS * packed.palette.length + 1 + counts.length + words.length];
        int position = 0;
        ints[position++] = LAYOUT_VERSION;
        ints[position++] = packed.indices.getBits();
        ints[position++] = packed.palette.length;
        for (int value : packed.palette) {
            ints[position++] = codec.getBlockId(value);
            ints[position++] = codec.getMetadata(value);
            ints[position++] = 0;
        }
        ints[position++] = counts.length;
        System.arraycopy(counts, 0, ints, position, counts.length);
        System.arraycopy(words, 0, ints, position + counts.length, words.length);
        return ints;
    }

    /** @throws IllegalArgumentException if the ints are damaged or of another layout version */
    static ReadStates readInts(int[] ints, StateCodec codec, @Nullable IntFunction<Object> resolver) {
        IntReader reader = new IntReader(ints);
        int version = reader.next();
        if (version != LAYOUT_VERSION) {
            throw new IllegalArgumentException("Layout version " + version + " (expected " + LAYOUT_VERSION + ")");
        }
        int bits = reader.next();
        int[] palette = new int[checkPaletteLength(reader.next())];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = decodeEntry(reader.next(), reader.next(), reader.next(), codec);
        }
        int[] counts = reader.nextWithLength();
        int[] words = reader.next(countWordHalves(bits));
        return new ReadStates(unpackStates(bits, palette, words, resolver), counts);
    }

    static void writePacketStates(PalettizedArray states, StateCodec codec, ByteBuffer buffer) {
        PackedStates packed = PackedStates.pack(states);
        buffer.put((byte) packed.indices.getBits());
        writeVarInt(packed.palette.length, buffer);
        for (int value : packed.palette) {
            writeVarInt(codec.getBlockId(value), buffer);
            writeVarInt(codec.getMetadata(value), buffer);
            writeVarInt(0, buffer);
        }
        packed.indices.putWordHalves(buffer);
    }

    static PalettizedArray readPacketStates(ByteBuffer buffer, StateCodec codec,
        @Nullable IntFunction<Object> resolver) {
        int bits = buffer.get();
        int[] palette = new int[checkPaletteLength(readVarInt(buffer))];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = decodeEntry(readVarInt(buffer), readVarInt(buffer), readVarInt(buffer), codec);
        }
        int[] halves = new int[countWordHalves(bits)];
        buffer.asIntBuffer()
            .get(halves);
        buffer.position(buffer.position() + halves.length * Integer.BYTES);
        return unpackStates(bits, palette, halves, resolver);
    }

    /** @throws IllegalArgumentException if {@code length} is out of range */
    private static int checkPaletteLength(int length) {
        if (length < 1 || length > PalettizedSection.SIZE) {
            throw new IllegalArgumentException(
                "Palette length " + length + " (expected 1 to " + PalettizedSection.SIZE + ")");
        }
        return length;
    }

    /** @throws IllegalArgumentException if the entry is out of range or has stored properties */
    private static int decodeEntry(int blockId, int metadata, int storedCount, StateCodec codec) {
        boolean validEntry = blockId >= 0 && blockId <= BlockStates.MAX_BLOCK_ID
            && metadata >= 0
            && metadata <= BlockStates.MAX_METADATA
            && storedCount == 0;
        if (!validEntry) {
            throw new IllegalArgumentException(
                "Palette entry of block ID " + blockId
                    + ", metadata "
                    + metadata
                    + " and "
                    + storedCount
                    + " stored properties (expected a block ID up to "
                    + BlockStates.MAX_BLOCK_ID
                    + ", metadata up to "
                    + BlockStates.MAX_METADATA
                    + " and 0 stored properties)");
        }
        return codec.getValue(blockId, metadata);
    }

    /** @throws IllegalArgumentException if {@code bits} is negative or over 32 */
    private static int countWordHalves(int bits) {
        if (bits < 0 || bits > Integer.SIZE) {
            throw new IllegalArgumentException("Bits " + bits + " (expected 0 to 32)");
        }
        return bits == 0 ? 0 : 2 * PalettizedArray.countWords(PalettizedSection.SIZE, bits);
    }

    /**
     * Returns the states of a saved palette and the palette's indices. An index past the palette reads as the value 0.
     *
     * @throws IllegalArgumentException if the bits don't fit the palette length
     */
    private static PalettizedArray unpackStates(int bits, int[] palette, int[] wordHalves,
        @Nullable IntFunction<Object> resolver) {
        if (palette.length <= MAX_PALETTE_SIZE) {
            return PalettizedArray.restore(PalettizedSection.SIZE, bits, palette, wordHalves, resolver);
        }
        if (bits != DIRECT_INDEX_BITS) {
            throw new IllegalArgumentException(
                "Bits " + bits
                    + " with "
                    + palette.length
                    + " palette entries (expected "
                    + DIRECT_INDEX_BITS
                    + " bits past "
                    + MAX_PALETTE_SIZE
                    + " entries)");
        }
        int[] values = new int[PalettizedSection.SIZE];
        PalettizedArray.restore(PalettizedSection.SIZE, bits, null, wordHalves, null)
            .copyValues(values);
        for (int i = 0; i < values.length; i++) {
            values[i] = values[i] < palette.length ? palette[values[i]] : 0;
        }
        return PalettizedArray.copyOf(values, resolver);
    }

    // counts of another palette size are from a damaged save, and the section counts its blocks
    @Nullable
    private static int[] matchCounts(PalettizedArray states, @Nullable int[] counts) {
        return counts != null && counts.length == states.getPaletteSize() ? counts : null;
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

    /** The states and palette counts of a section, as {@link #readInts} reads them. */
    static final class ReadStates {

        final PalettizedArray states;
        // null where the save doesn't have counts
        @Nullable
        final int[] counts;

        ReadStates(PalettizedArray states, @Nullable int[] counts) {
            this.states = states;
            this.counts = counts;
        }
    }

    /**
     * The states of a section as a palette of state values and the palette index of each entry. Saves and packets
     * store this form. A section of more than 256 states has a palette too, and the indices take 16 bits.
     */
    private static final class PackedStates {

        final int[] palette;
        // the palette index of each entry
        final PalettizedArray indices;

        private PackedStates(int[] palette, PalettizedArray indices) {
            this.palette = palette;
            this.indices = indices;
        }

        static PackedStates pack(PalettizedArray states) {
            int[] palette = states.copyPalette();
            if (palette != null) {
                return new PackedStates(palette, states);
            }
            int[] values = new int[PalettizedSection.SIZE];
            states.copyValues(values);
            // an array whose words store the values themselves can have 256 or fewer distinct values again
            PalettizedArray packed = PalettizedArray.copyOf(values, null);
            palette = packed.copyPalette();
            if (palette != null) {
                return new PackedStates(palette, packed);
            }
            Map<Integer, Integer> indices = new HashMap<>();
            int[] distinct = new int[PalettizedSection.SIZE];
            for (int i = 0; i < values.length; i++) {
                Integer index = indices.get(values[i]);
                if (index == null) {
                    index = indices.size();
                    indices.put(values[i], index);
                    distinct[index] = values[i];
                }
                values[i] = index;
            }
            return new PackedStates(Arrays.copyOf(distinct, indices.size()), PalettizedArray.copyOf(values, null));
        }

        /** Returns the number of entries with each palette index. */
        int[] countEntries() {
            int[] counts = indices.countPaletteValues();
            if (counts != null) {
                return counts;
            }
            counts = new int[palette.length];
            int[] values = new int[PalettizedSection.SIZE];
            indices.copyValues(values);
            for (int value : values) {
                counts[value]++;
            }
            return counts;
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
