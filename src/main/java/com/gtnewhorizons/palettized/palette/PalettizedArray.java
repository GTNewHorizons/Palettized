package com.gtnewhorizons.palettized.palette;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

/**
 * Stores a fixed number of int values as a palette of the distinct values and the palette index of each entry. Each
 * index takes the fewest bits that can address the palette, rounded up to a power of 2, and the indices are packed into
 * long words. Past {@link #MAX_PALETTE_SIZE} values, the words store the values themselves.
 *
 * <p>
 * An array with a resolver keeps the object of each palette value, such as the {@code Block} of a block ID, and
 * {@link #getObject} returns the object without calling the resolver.
 *
 * <p>
 * {@link #set} returns a larger copy when the array doesn't have room for a value. Call set() from one thread at a
 * time,
 * and store the array it returns where readers find the array. Other threads may read without a lock, from this array
 * or from an array that set() replaced. A read during a set() that adds a value to the palette can return the value 0
 * or its object.
 */
public final class PalettizedArray {

    private static final int MAX_PALETTE_SIZE = 256;
    private static final int MAX_LINEAR_PALETTE_SIZE = 16;

    // the constructors fill the words, so the final fields publish the words to other threads
    private final int size;
    private final int bits;
    private final int valuesPerWord;
    // bits is a power of 2, so the word of an entry is index >>> wordShift, and the entry's shift in the word is
    // (index & indexMask) << bitsShift
    private final int wordShift;
    private final int indexMask;
    private final int bitsShift;
    private final int mask;
    private final long[] words;
    // null where the words store the values themselves
    @Nullable
    private final int[] palette;
    @Nullable
    private final IntFunction<Object> resolver;
    // the resolver's object of each palette value, which only the writer fills. Null without a resolver or a palette
    @Nullable
    private final Object[] objects;
    private int paletteSize;
    @Nullable
    private PaletteIndex paletteIndex;

    /** @throws IllegalArgumentException if {@code size} is less than 1 */
    public PalettizedArray(int size, int initialValue, @Nullable IntFunction<Object> resolver) {
        this(checkSize(size), 0, new int[] { initialValue }, 1, resolver);
    }

    /**
     * Returns an array of {@code values}, in two passes. The first pass collects the palette, and the second packs the
     * entries with the final bits.
     *
     * @throws IllegalArgumentException if a value is negative, or {@code values} is empty
     */
    public static PalettizedArray copyOf(int[] values, @Nullable IntFunction<Object> resolver) {
        checkSize(values.length);
        PalettizedArray collector = new PalettizedArray(0, Byte.SIZE, new int[MAX_PALETTE_SIZE], 0, null);
        boolean direct = false;
        int allBits = 0;
        int previous = -1;
        for (int value : values) {
            allBits |= value;
            if (value != previous && !direct) {
                direct = collector.findOrAdd(value) < 0;
                previous = value;
            }
        }
        if (allBits < 0) {
            throw new IllegalArgumentException("A negative value among " + values.length + " (expected 0 or more)");
        }
        if (direct) {
            return new PalettizedArray(values, countBitsToHold(allBits), null, 0, resolver);
        }
        int paletteSize = collector.paletteSize;
        int bits = paletteSize == 1 ? 0 : countBitsToHold(paletteSize - 1);
        return new PalettizedArray(values, bits, Arrays.copyOf(collector.palette, 1 << bits), paletteSize, resolver);
    }

    /**
     * Returns an array from the parts that {@link #getBits}, {@link #copyPalette} and {@link #copyWordHalves} give,
     * such as a saved section. An index past the palette reads as 0, and a missing word as all 0.
     *
     * @param palette null where the words store the values themselves
     * @throws IllegalArgumentException if {@code bits} isn't 0, 1, 2, 4, 8, 16 or 32, the palette doesn't fit in
     *                                  {@code bits}, or {@code size} is less than 1
     */
    public static PalettizedArray restore(int size, int bits, @Nullable int[] palette, int[] wordHalves,
        @Nullable IntFunction<Object> resolver) {
        checkSize(size);
        boolean validBits = bits == 0 || (bits <= Integer.SIZE && Integer.bitCount(bits) == 1);
        boolean validPalette = palette == null ? bits >= 1
            : bits <= Byte.SIZE && palette.length >= 1 && palette.length <= 1 << bits;
        if (!(validBits && validPalette)) {
            throw new IllegalArgumentException(
                "Bits " + bits
                    + " with "
                    + (palette == null ? "no palette" : palette.length + " palette values")
                    + " (expected 0, 1, 2, 4, 8, 16 or 32 bits, and a palette of 1 to 2^bits values up to 8 bits)");
        }
        int[] fullPalette = palette == null ? null : Arrays.copyOf(palette, 1 << bits);
        return new PalettizedArray(size, bits, fullPalette, palette == null ? 0 : palette.length, resolver, wordHalves);
    }

    // a single-value array has 0 bits and one word that holds every entry, so a read of it doesn't branch
    private PalettizedArray(int size, int bits, @Nullable int[] palette, int paletteSize,
        @Nullable IntFunction<Object> resolver) {
        this.size = size;
        this.bits = bits;
        this.valuesPerWord = bits == 0 ? Math.max(size, 1) : Long.SIZE / bits;
        this.wordShift = bits == 0 ? Integer.SIZE - 1 : Integer.numberOfTrailingZeros(valuesPerWord);
        this.indexMask = bits == 0 ? 0 : valuesPerWord - 1;
        this.bitsShift = bits == 0 ? 0 : Integer.numberOfTrailingZeros(bits);
        this.mask = (int) ((1L << bits) - 1);
        this.words = new long[(size + valuesPerWord - 1) / valuesPerWord];
        this.palette = palette;
        this.paletteSize = paletteSize;
        this.resolver = resolver;
        this.objects = resolver != null && palette != null ? new Object[palette.length] : null;
        for (int i = 0; objects != null && i < paletteSize; i++) {
            objects[i] = resolver.apply(palette[i]);
        }
        if (paletteSize > MAX_LINEAR_PALETTE_SIZE) {
            indexPalette();
        }
    }

    // packs the values in index order, one word at a time
    private PalettizedArray(int[] values, int bits, @Nullable int[] palette, int paletteSize,
        @Nullable IntFunction<Object> resolver) {
        this(values.length, bits, palette, paletteSize, resolver);
        int value = -1;
        int stored = 0;
        int entry = 0;
        for (int word = 0; word < words.length; word++) {
            long packed = 0;
            int end = Math.min(entry + valuesPerWord, size);
            for (int shift = 0; entry < end; entry++, shift += bits) {
                if (values[entry] != value) {
                    value = values[entry];
                    stored = findOrAdd(value);
                }
                packed |= (long) stored << shift;
            }
            words[word] = packed;
        }
    }

    // each word is two ints, low half first
    private PalettizedArray(int size, int bits, @Nullable int[] palette, int paletteSize,
        @Nullable IntFunction<Object> resolver, int[] wordHalves) {
        this(size, bits, palette, paletteSize, resolver);
        for (int word = 0; word < words.length && 2 * word + 1 < wordHalves.length; word++) {
            words[word] = wordHalves[2 * word] & 0xFFFFFFFFL | (long) wordHalves[2 * word + 1] << Integer.SIZE;
        }
    }

    // copies the entries of source in index order, through remap where remap isn't null, and marks each index of
    // source that an entry holds where used isn't null
    private PalettizedArray(PalettizedArray source, int bits, @Nullable int[] palette, int paletteSize,
        @Nullable int[] remap, @Nullable boolean[] used) {
        this(source.size, bits, palette, paletteSize, source.resolver);
        if (remap == null && used == null && bits == source.bits) {
            System.arraycopy(source.words, 0, words, 0, words.length);
            return;
        }
        int entry = 0;
        for (int word = 0; word < words.length; word++) {
            long packed = 0;
            int end = Math.min(entry + valuesPerWord, size);
            for (int shift = 0; entry < end; entry++, shift += bits) {
                int stored = source.readStored(entry);
                if (used != null) {
                    used[stored] = true;
                }
                packed |= (long) (remap == null ? stored : remap[stored]) << shift;
            }
            words[word] = packed;
        }
    }

    private static int checkSize(int size) {
        if (size < 1) {
            throw new IllegalArgumentException("Size " + size + " (expected 1 or more)");
        }
        return size;
    }

    public int get(int index) {
        int stored = readStored(index);
        return palette == null ? stored : palette[stored];
    }

    /**
     * Returns the resolver's object of the value at {@code index}, or null where the resolver returns null.
     *
     * @throws NullPointerException if the array doesn't have a resolver
     */
    @Nullable
    public Object getObject(int index) {
        int stored = readStored(index);
        if (objects != null) {
            Object object = objects[stored];
            // a reader on another thread can see an index before the writer fills the index's object
            return object != null ? object : resolver.apply(palette[stored]);
        }
        return resolver.apply(palette == null ? stored : palette[stored]);
    }

    /** Returns the resolver's object of palette value {@code paletteIndex}, as {@link #getObject} does. */
    @Nullable
    public Object getPaletteObject(int paletteIndex) {
        Object object = objects != null ? objects[paletteIndex] : null;
        return object != null ? object : resolver.apply(palette[paletteIndex]);
    }

    /**
     * Sets the entry at {@code index} to {@code value}. Returns this array, or a larger copy with the change when this
     * array doesn't have room for {@code value}.
     *
     * @throws IllegalArgumentException if {@code value} is negative
     */
    public PalettizedArray set(int index, int value) {
        if (value < 0) {
            throw new IllegalArgumentException("Value " + value + " at index " + index + " (expected 0 or more)");
        }
        int stored = findOrAdd(value);
        if (stored >= 0) {
            // a single-value array has nothing to write
            if (bits != 0) {
                setStored(index, stored);
            }
            return this;
        }
        PalettizedArray resized = resizeFor(value);
        resized.setStored(index, resized.findOrAdd(value));
        return resized;
    }

    /**
     * Sets the entry at {@code index} to the palette value whose object is {@code object}, compared by identity, and
     * returns true. Returns false without a change when a palette of up to {@link #MAX_LINEAR_PALETTE_SIZE} values
     * doesn't have the object, or the palette is larger.
     */
    public boolean trySetObject(int index, Object object) {
        if (objects == null || paletteSize > MAX_LINEAR_PALETTE_SIZE) {
            return false;
        }
        for (int i = 0; i < paletteSize; i++) {
            if (objects[i] == object) {
                if (bits != 0) {
                    setStored(index, i);
                }
                return true;
            }
        }
        return false;
    }

    public PalettizedArray copy() {
        return new PalettizedArray(this, bits, palette == null ? null : palette.clone(), paletteSize, null, null);
    }

    /** Copies the values into the first {@code size} entries of {@code target}, reading one word at a time. */
    public void copyValues(int[] target) {
        int entry = 0;
        for (long word : words) {
            int end = Math.min(entry + valuesPerWord, size);
            for (int shift = 0; entry < end; entry++, shift += bits) {
                int stored = (int) (word >>> shift) & mask;
                target[entry] = palette == null ? stored : palette[stored];
            }
        }
    }

    public int getBits() {
        return bits;
    }

    /** Returns the number of palette values, or 0 where the words store the values themselves. */
    public int getPaletteSize() {
        return palette == null ? 0 : paletteSize;
    }

    /** Returns the palette values in palette order, or null where the words store the values themselves. */
    @Nullable
    public int[] copyPalette() {
        return palette == null ? null : Arrays.copyOf(palette, paletteSize);
    }

    /** Returns the words as two ints each, low half first. A single-value array returns no words. */
    public int[] copyWordHalves() {
        if (bits == 0) {
            return new int[0];
        }
        int[] halves = new int[2 * words.length];
        for (int word = 0; word < words.length; word++) {
            halves[2 * word] = (int) words[word];
            halves[2 * word + 1] = (int) (words[word] >>> Integer.SIZE);
        }
        return halves;
    }

    /** Puts the ints of {@link #copyWordHalves} into {@code buffer}, in the buffer's byte order. */
    public void putWordHalves(ByteBuffer buffer) {
        if (bits == 0) {
            return;
        }
        // a big-endian long puts its high half first
        boolean bigEndian = buffer.order() == ByteOrder.BIG_ENDIAN;
        for (long word : words) {
            buffer.putLong(bigEndian ? Long.rotateLeft(word, Integer.SIZE) : word);
        }
    }

    /**
     * Returns the number of entries with each palette value, in palette order, or null where the words store the
     * values themselves.
     */
    @Nullable
    public int[] countPaletteValues() {
        if (palette == null) {
            return null;
        }
        int[] counts = new int[paletteSize];
        if (bits == 0) {
            counts[0] = size;
            return counts;
        }
        if (bits <= 2) {
            countByBitCount(counts);
        } else if (bits == 4) {
            countNibbles(counts);
        } else {
            countEntries(counts);
        }
        return counts;
    }

    /** Returns the number of words that {@link #copyWordHalves} gives for {@code size} entries of {@code bits}. */
    public static int countWords(int size, int bits) {
        int valuesPerWord = bits == 0 ? size : Long.SIZE / bits;
        return (size + valuesPerWord - 1) / valuesPerWord;
    }

    private int readStored(int index) {
        return (int) (words[index >>> wordShift] >>> ((index & indexMask) << bitsShift)) & mask;
    }

    private void setStored(int index, int stored) {
        int word = index >>> wordShift;
        int shift = (index & indexMask) << bitsShift;
        words[word] = words[word] & ~((mask & 0xFFFFFFFFL) << shift) | (stored & 0xFFFFFFFFL) << shift;
    }

    /**
     * Returns the stored form of {@code value}, or -1 when the array doesn't have room for the value. A new value goes
     * into the palette when the palette has room.
     */
    private int findOrAdd(int value) {
        if (palette == null) {
            return (value & ~mask) == 0 ? value : -1;
        }
        int found = paletteIndex != null ? paletteIndex.get(value) : findLinearly(value);
        if (found >= 0 || paletteSize == palette.length) {
            return found;
        }
        int added = paletteSize;
        palette[added] = value;
        if (objects != null) {
            objects[added] = resolver.apply(value);
        }
        paletteSize++;
        if (paletteIndex != null) {
            paletteIndex.put(value, added);
        } else if (paletteSize > MAX_LINEAR_PALETTE_SIZE) {
            indexPalette();
        }
        return added;
    }

    private int findLinearly(int value) {
        for (int i = 0; i < paletteSize; i++) {
            if (palette[i] == value) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Returns a copy with room for {@code value}. The copy that grows the array marks the palette values in use, and
     * when the entries don't use them all, a copy without the unused values takes its place.
     */
    private PalettizedArray resizeFor(int value) {
        if (palette == null) {
            return new PalettizedArray(this, countBitsToHold(value), null, 0, null, null);
        }
        // the palette is full, so every index of an entry is in the palette
        boolean[] used = new boolean[paletteSize];
        PalettizedArray grown;
        if (paletteSize < MAX_PALETTE_SIZE) {
            int widerBits = bits == 0 ? 1 : bits * 2;
            grown = new PalettizedArray(
                this,
                widerBits,
                Arrays.copyOf(palette, 1 << widerBits),
                paletteSize,
                null,
                used);
        } else {
            int maxValue = value;
            for (int i = 0; i < paletteSize; i++) {
                maxValue = Math.max(maxValue, palette[i]);
            }
            grown = new PalettizedArray(this, countBitsToHold(maxValue), null, 0, palette, used);
        }
        PalettizedArray compacted = compact(used);
        return compacted != null ? compacted : grown;
    }

    // a palette keeps a value after the last entry with the value changes, so a section that held many blocks over time
    // has values that no entry uses. Dropping them makes room without growing the palette. Returns null when the
    // entries use every value
    @Nullable
    private PalettizedArray compact(boolean[] used) {
        int[] remap = new int[paletteSize];
        int[] newPalette = new int[palette.length];
        int newSize = 0;
        for (int i = 0; i < paletteSize; i++) {
            if (used[i]) {
                remap[i] = newSize;
                newPalette[newSize++] = palette[i];
            }
        }
        if (newSize == paletteSize) {
            return null;
        }
        return new PalettizedArray(this, bits, newPalette, newSize, remap, null);
    }

    // rounded up to a power of 2
    private static int countBitsToHold(int value) {
        int bits = Math.max(1, Integer.SIZE - Integer.numberOfLeadingZeros(value));
        return bits == 1 ? 1 : Integer.highestOneBit(bits - 1) << 1;
    }

    private void indexPalette() {
        paletteIndex = new PaletteIndex(palette.length);
        for (int i = 0; i < paletteSize; i++) {
            paletteIndex.put(palette[i], i);
        }
    }

    // counts the entries of each index with Long.bitCount over whole words. Unused fields of the last word hold index
    // 0, so index 0 is the remainder of the entries
    private void countByBitCount(int[] counts) {
        final long LOW_BITS = 0x5555555555555555L;
        int[] indexCounts = new int[1 << bits];
        for (long word : words) {
            if (bits == 1) {
                indexCounts[1] += Long.bitCount(word);
            } else {
                long low = word & LOW_BITS;
                long high = word >>> 1 & LOW_BITS;
                indexCounts[1] += Long.bitCount(low & ~high);
                indexCounts[2] += Long.bitCount(high & ~low);
                indexCounts[3] += Long.bitCount(low & high);
            }
        }
        indexCounts[0] = size;
        for (int i = 1; i < indexCounts.length; i++) {
            indexCounts[0] -= indexCounts[i];
        }
        // an index past the palette is a value 0 from a damaged save, which the palette doesn't count
        System.arraycopy(indexCounts, 0, counts, 0, Math.min(paletteSize, indexCounts.length));
    }

    // counts the entries of each palette index in whole words: a word XOR 16 copies of the index has a zero nibble
    // where
    // an entry has the index, and Long.bitCount counts the zero nibbles. Unused fields of the last word hold index 0
    private void countNibbles(int[] counts) {
        final long ONE_PER_NIBBLE = 0x1111111111111111L;
        for (int index = 0; index < paletteSize; index++) {
            long pattern = index * ONE_PER_NIBBLE;
            int count = 0;
            for (long word : words) {
                long differences = word ^ pattern;
                differences |= differences >>> 1;
                differences |= differences >>> 2;
                count += Long.bitCount(~differences & ONE_PER_NIBBLE);
            }
            counts[index] = count;
        }
        counts[0] -= words.length * valuesPerWord - size;
    }

    private void countEntries(int[] counts) {
        int entry = 0;
        for (long word : words) {
            int end = Math.min(entry + valuesPerWord, size);
            for (int shift = 0; entry < end; entry++, shift += bits) {
                int stored = (int) (word >>> shift) & mask;
                // an index past the palette is a value 0 from a damaged save, which the palette doesn't count
                if (stored < paletteSize) {
                    counts[stored]++;
                }
            }
        }
    }

    /** Maps each palette value to the value's palette index in an open-addressing hash table. */
    private static final class PaletteIndex {

        private final int[] values;
        // the palette index plus 1, or 0 for an empty slot
        private final int[] indices;
        private final int slotMask;
        private final int hashShift;

        /** @param paletteLength a power of 2 */
        PaletteIndex(int paletteLength) {
            int slots = paletteLength * 2;
            values = new int[slots];
            indices = new int[slots];
            slotMask = slots - 1;
            hashShift = Integer.SIZE - Integer.numberOfTrailingZeros(slots);
        }

        int get(int value) {
            for (int slot = computeSlot(value);; slot = slot + 1 & slotMask) {
                int stored = indices[slot];
                if (stored == 0) {
                    return -1;
                }
                if (values[slot] == value) {
                    return stored - 1;
                }
            }
        }

        void put(int value, int index) {
            int slot = computeSlot(value);
            while (indices[slot] != 0) {
                slot = slot + 1 & slotMask;
            }
            values[slot] = value;
            indices[slot] = index + 1;
        }

        // Fibonacci hashing
        private int computeSlot(int value) {
            final int PHI = 0x9E3779B9;
            return value * PHI >>> hashShift;
        }
    }
}
