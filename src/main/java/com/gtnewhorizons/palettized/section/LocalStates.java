package com.gtnewhorizons.palettized.section;

import java.util.Arrays;

import javax.annotation.Nullable;

/**
 * Numbers the (block ID, metadata) pairs of one section from 0 in first-call order of {@link #getValue}.
 * {@code LocalStates} doesn't use the block registry. Saved values are dropped.
 */
final class LocalStates implements StateCodec {

    private static final int INITIAL_SLOTS = 64;

    private int[] blockIds = new int[INITIAL_SLOTS / 2];
    private int[] metadata = new int[INITIAL_SLOTS / 2];
    private int count;
    // an open-addressing table of pairs. A slot holds the pair's value plus 1, or 0 when the slot is empty
    private long[] slotPairs = new long[INITIAL_SLOTS];
    private int[] slotValues = new int[INITIAL_SLOTS];
    // the sections of a world have long runs of one pair
    private long lastPair = -1;
    private int lastValue;

    @Override
    public int getBlockId(int value) {
        return blockIds[value];
    }

    @Override
    public int getMetadata(int value) {
        return metadata[value];
    }

    @Nullable
    @Override
    public int[] getSavedNumbers(int value) {
        return null;
    }

    @Override
    public int getValue(int blockId, int metadataValue, int[] savedNumbers) {
        return getValue(blockId, metadataValue);
    }

    int getValue(int blockId, int metadataValue) {
        long pair = (long) blockId << Integer.SIZE | metadataValue;
        if (pair == lastPair) {
            return lastValue;
        }
        int slot = findSlot(pair);
        int value = slotValues[slot] - 1;
        if (value < 0) {
            value = add(blockId, metadataValue);
            slotPairs[slot] = pair;
            slotValues[slot] = value + 1;
            if (2 * count > slotPairs.length) {
                growSlots();
            }
        }
        lastPair = pair;
        lastValue = value;
        return value;
    }

    private int add(int blockId, int metadataValue) {
        if (count == blockIds.length) {
            blockIds = Arrays.copyOf(blockIds, count * 2);
            metadata = Arrays.copyOf(metadata, count * 2);
        }
        blockIds[count] = blockId;
        metadata[count] = metadataValue;
        return count++;
    }

    /** Returns the slot of {@code pair}, or the empty slot for {@code pair}. */
    private int findSlot(long pair) {
        final long GOLDEN_RATIO = 0x9E3779B97F4A7C15L;
        int slotMask = slotPairs.length - 1;
        int slot = (int) (pair * GOLDEN_RATIO >>> Integer.SIZE) & slotMask;
        while (slotValues[slot] != 0 && slotPairs[slot] != pair) {
            slot = slot + 1 & slotMask;
        }
        return slot;
    }

    private void growSlots() {
        long[] oldPairs = slotPairs;
        int[] oldValues = slotValues;
        slotPairs = new long[oldPairs.length * 2];
        slotValues = new int[oldValues.length * 2];
        for (int i = 0; i < oldPairs.length; i++) {
            if (oldValues[i] != 0) {
                int slot = findSlot(oldPairs[i]);
                slotPairs[slot] = oldPairs[i];
                slotValues[slot] = oldValues[i];
            }
        }
    }
}
