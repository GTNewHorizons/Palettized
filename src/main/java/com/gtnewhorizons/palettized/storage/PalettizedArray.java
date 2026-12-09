package com.gtnewhorizons.palettized.storage;

import java.util.Arrays;

import javax.annotation.Nullable;

/**
 * Stores a fixed number of int values as a palette of the distinct values and the palette index of each entry. Each
 * index takes the fewest bits that can address the palette, and the indices are packed into long words. Past
 * {@link Layout#MAX_PALETTE_SIZE} values, the words store the values themselves.
 *
 * <p>
 * Call {@link #set} from one thread at a time. Other threads may call {@link #get} without a lock, and a get() during a
 * set() that adds a value to the palette can return 0.
 */
public final class PalettizedArray {

    // a reader on another thread must not see a resized layout before the writer fills the layout
    private volatile Layout layout;

    public PalettizedArray(int size, int initialValue) {
        layout = new Layout(size, 0, new int[] { initialValue }, 1);
    }

    /** @throws IllegalArgumentException if a value is negative */
    public PalettizedArray(int[] values) {
        this(values.length, values[0]);
        for (int i = 1; i < values.length; i++) {
            set(i, values[i]);
        }
    }

    private PalettizedArray(Layout layout) {
        this.layout = layout;
    }

    public PalettizedArray copy() {
        return new PalettizedArray(layout.copy());
    }

    public int[] copyValues() {
        Layout current = layout;
        int[] values = new int[current.size];
        for (int i = 0; i < values.length; i++) {
            values[i] = current.decode(current.readStored(i));
        }
        return values;
    }

    public int get(int index) {
        Layout current = layout;
        return current.decode(current.readStored(index));
    }

    /**
     * Sets the entry at {@code index}, and returns the entry's previous value.
     *
     * @throws IllegalArgumentException if {@code value} is negative
     */
    public int set(int index, int value) {
        if (value < 0) {
            throw new IllegalArgumentException("Value " + value + " at index " + index + " (expected 0 or more)");
        }
        Layout current = layout;
        int stored = current.findOrAdd(value);
        if (stored < 0) {
            current = current.resizeFor(value);
            layout = current;
            stored = current.findOrAdd(value);
        }
        return current.decode(current.getAndSet(index, stored));
    }

    /** A {@code Layout} is the words and palette of a {@link PalettizedArray}. A resize replaces the layout. */
    private static final class Layout {

        private static final int MAX_PALETTE_SIZE = 256;
        private static final int MAX_LINEAR_PALETTE_SIZE = 16;

        private final int size;
        private final int bits;
        private final int valuesPerWord;
        private final long mask;
        private final long[] words;
        // null where the words store the values themselves
        @Nullable
        private final int[] palette;
        private int paletteSize;
        @Nullable
        private PaletteIndex paletteIndex;

        Layout(int size, int bits, @Nullable int[] palette, int paletteSize) {
            this.size = size;
            this.bits = bits;
            this.valuesPerWord = bits == 0 ? 0 : Long.SIZE / bits;
            this.mask = (1L << bits) - 1;
            this.words = new long[bits == 0 ? 0 : (size + valuesPerWord - 1) / valuesPerWord];
            this.palette = palette;
            this.paletteSize = paletteSize;
            if (paletteSize > MAX_LINEAR_PALETTE_SIZE) {
                indexPalette();
            }
        }

        Layout copy() {
            Layout copied = new Layout(size, bits, palette == null ? null : palette.clone(), paletteSize);
            System.arraycopy(words, 0, copied.words, 0, words.length);
            return copied;
        }

        int readStored(int index) {
            if (bits == 0) {
                return 0;
            }
            int word = index / valuesPerWord;
            int shift = (index - word * valuesPerWord) * bits;
            return (int) (words[word] >>> shift & mask);
        }

        int decode(int stored) {
            return palette == null ? stored : palette[stored];
        }

        int getAndSet(int index, int stored) {
            if (bits == 0) {
                return 0;
            }
            int word = index / valuesPerWord;
            int shift = (index - word * valuesPerWord) * bits;
            long current = words[word];
            words[word] = current & ~(mask << shift) | (long) stored << shift;
            return (int) (current >>> shift & mask);
        }

        /**
         * Returns the stored form of {@code value}, or -1 when the layout doesn't have room for the value. A new value
         * goes into the palette when the palette has room.
         */
        int findOrAdd(int value) {
            if (palette == null) {
                return value <= mask ? value : -1;
            }
            int found = paletteIndex != null ? paletteIndex.get(value) : findLinearly(value);
            if (found >= 0 || paletteSize == palette.length) {
                return found;
            }
            int added = paletteSize++;
            palette[added] = value;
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
         * Returns a layout with the entries of this layout and room for {@code value}. Removes the palette values that
         * the entries don't use before the palette grows.
         */
        Layout resizeFor(int value) {
            if (palette == null) {
                return copyTo(new Layout(size, countBitsToHold(value), null, 0), false);
            }
            Layout compacted = compact();
            if (compacted != null) {
                return compacted;
            }
            if (paletteSize < MAX_PALETTE_SIZE) {
                int widerBits = bits + 1;
                return copyTo(new Layout(size, widerBits, Arrays.copyOf(palette, 1 << widerBits), paletteSize), false);
            }
            int maxValue = value;
            for (int i = 0; i < paletteSize; i++) {
                maxValue = Math.max(maxValue, palette[i]);
            }
            return copyTo(new Layout(size, countBitsToHold(maxValue), null, 0), true);
        }

        // vanilla sets a position's block and metadata in two calls. The state between the two calls stays in the
        // palette after the second call
        @Nullable
        private Layout compact() {
            if (bits == 0) {
                return null;
            }
            boolean[] used = new boolean[paletteSize];
            for (int i = 0; i < size; i++) {
                used[readStored(i)] = true;
            }
            int[] newIndices = new int[paletteSize];
            int[] newPalette = new int[palette.length];
            int newSize = 0;
            for (int i = 0; i < paletteSize; i++) {
                if (used[i]) {
                    newIndices[i] = newSize;
                    newPalette[newSize++] = palette[i];
                }
            }
            if (newSize == paletteSize) {
                return null;
            }
            Layout compacted = new Layout(size, bits, newPalette, newSize);
            for (int i = 0; i < size; i++) {
                compacted.getAndSet(i, newIndices[readStored(i)]);
            }
            return compacted;
        }

        private Layout copyTo(Layout target, boolean decodeValues) {
            for (int i = 0; i < size; i++) {
                int stored = readStored(i);
                target.getAndSet(i, decodeValues ? decode(stored) : stored);
            }
            return target;
        }

        private static int countBitsToHold(int value) {
            return Math.max(1, Integer.SIZE - Integer.numberOfLeadingZeros(value));
        }

        private void indexPalette() {
            paletteIndex = new PaletteIndex(palette.length);
            for (int i = 0; i < paletteSize; i++) {
                paletteIndex.put(palette[i], i);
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
