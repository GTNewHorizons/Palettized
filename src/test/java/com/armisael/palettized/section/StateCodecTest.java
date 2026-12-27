package com.armisael.palettized.section;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Checks the saved values of {@link IStateCodec} entries in saves. */
class StateCodecTest {

    /** A codec that drops saved values reads the whole entry, so the entry after it reads as written. */
    @Test
    void entryWithSavedValuesIsReadWhole() {
        final int BLOCK_ID = 300;
        final int METADATA = 7;
        int[] entries = { BLOCK_ID, METADATA | IStateCodec.SAVED_VALUES, 3, 5, -1, 0, BLOCK_ID + 1, METADATA + 1 };
        LocalStates states = new LocalStates();
        Iterator<Integer> input = toList(entries).iterator();
        int first = states.readValue(input::next);
        int second = states.readValue(input::next);
        assertFalse(input.hasNext());
        assertEquals(BLOCK_ID, states.getBlockId(first));
        assertEquals(METADATA, states.getMetadata(first));
        assertEquals(BLOCK_ID + 1, states.getBlockId(second));
        assertEquals(METADATA + 1, states.getMetadata(second));
    }

    @Test
    void damagedSavedValuesThrow() {
        int[][] entries = { { 1, IStateCodec.SAVED_VALUES, -1 },
            { 1, IStateCodec.SAVED_VALUES, IStateCodec.MAX_SAVED_VALUES + 1 }, { 1, IStateCodec.SAVED_VALUES << 1 } };
        for (int[] entry : entries) {
            Iterator<Integer> input = toList(entry).iterator();
            assertThrows(IllegalArgumentException.class, () -> new LocalStates().readValue(input::next));
        }
    }

    private static List<Integer> toList(int[] values) {
        List<Integer> list = new ArrayList<>();
        for (int value : values) {
            list.add(value);
        }
        return list;
    }
}
