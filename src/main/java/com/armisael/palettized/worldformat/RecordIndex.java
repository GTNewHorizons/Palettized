package com.armisael.palettized.worldformat;

import java.nio.ByteBuffer;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.annotation.Nullable;

import com.google.common.hash.HashCode;

/** Maps order keys to record locations. The arrays need about a quarter of the memory of a {@link TreeMap}. */
final class RecordIndex {

    private static final int HASH_LONGS = 2;

    // sorted. The other arrays have the location of a key at the position of the key
    private long[] orderKeys;
    private int[] starts;
    private int[] sizes;
    private long[] hashes;
    // `PalettizedFile.LOADED_GROUPS` compares groups by identity. Keep the group's object for all records of the group
    private RecordGroup[] groups;
    private int size;

    RecordIndex(int capacity) {
        orderKeys = new long[capacity];
        starts = new int[capacity];
        sizes = new int[capacity];
        hashes = new long[capacity * HASH_LONGS];
        groups = new RecordGroup[capacity];
    }

    int size() {
        return size;
    }

    boolean isEmpty() {
        return size == 0;
    }

    boolean contains(long orderKey) {
        return find(orderKey) >= 0;
    }

    @Nullable
    RecordLocation get(long orderKey) {
        int position = find(orderKey);
        return position >= 0 ? getLocation(position) : null;
    }

    /** Returns the previous location of the record. */
    @Nullable
    RecordLocation put(long orderKey, RecordLocation location) {
        int position = find(orderKey);
        RecordLocation previous = null;
        if (position >= 0) {
            previous = getLocation(position);
        } else {
            position = ~position;
            insert(position, orderKey);
        }

        starts[position] = (int) location.start();
        sizes[position] = location.size();
        ByteBuffer.wrap(
            location.hash()
                .asBytes())
            .asLongBuffer()
            .get(hashes, position * HASH_LONGS, HASH_LONGS);
        groups[position] = location.group();
        return previous;
    }

    private void insert(int position, long orderKey) {
        final int MIN_GROWTH = 16;
        final int GROWTH_DIVISOR = 8;
        if (size == orderKeys.length) {
            int capacity = size + Math.max(MIN_GROWTH, size / GROWTH_DIVISOR);
            orderKeys = Arrays.copyOf(orderKeys, capacity);
            starts = Arrays.copyOf(starts, capacity);
            sizes = Arrays.copyOf(sizes, capacity);
            hashes = Arrays.copyOf(hashes, capacity * HASH_LONGS);
            groups = Arrays.copyOf(groups, capacity);
        }
        move(position, position + 1);
        orderKeys[position] = orderKey;
        size++;
    }

    @Nullable
    RecordLocation remove(long orderKey) {
        int position = find(orderKey);
        if (position < 0) {
            return null;
        }
        RecordLocation removed = getLocation(position);
        move(position + 1, position);
        size--;
        groups[size] = null;
        return removed;
    }

    private void move(int from, int to) {
        int count = size - from;
        System.arraycopy(orderKeys, from, orderKeys, to, count);
        System.arraycopy(starts, from, starts, to, count);
        System.arraycopy(sizes, from, sizes, to, count);
        System.arraycopy(hashes, from * HASH_LONGS, hashes, to * HASH_LONGS, count * HASH_LONGS);
        System.arraycopy(groups, from, groups, to, count);
    }

    /** Returns the records with keys from {@code firstKey} up to but not including {@code endKey}, sorted by key. */
    List<Map.Entry<Long, RecordLocation>> select(long firstKey, long endKey) {
        List<Map.Entry<Long, RecordLocation>> records = new ArrayList<>();
        int first = find(firstKey);
        for (int i = first >= 0 ? first : ~first; i < size && orderKeys[i] < endKey; i++) {
            records.add(new AbstractMap.SimpleImmutableEntry<>(orderKeys[i], getLocation(i)));
        }
        return records;
    }

    void forEach(RecordConsumer consumer) {
        for (int i = 0; i < size; i++) {
            consumer.accept(orderKeys[i], getLocation(i));
        }
    }

    SortedMap<Long, RecordLocation> toMap() {
        SortedMap<Long, RecordLocation> records = new TreeMap<>();
        forEach(records::put);
        return records;
    }

    /** Returns the position of the key, or {@code ~position} of the first larger key when the index lacks the key. */
    private int find(long orderKey) {
        return Arrays.binarySearch(orderKeys, 0, size, orderKey);
    }

    private RecordLocation getLocation(int position) {
        byte[] hash = new byte[HASH_LONGS * Long.BYTES];
        ByteBuffer.wrap(hash)
            .asLongBuffer()
            .put(hashes, position * HASH_LONGS, HASH_LONGS);
        return new RecordLocation(
            Integer.toUnsignedLong(starts[position]),
            sizes[position],
            HashCode.fromBytes(hash),
            groups[position]);
    }

    interface RecordConsumer {

        void accept(long orderKey, RecordLocation location);
    }
}
