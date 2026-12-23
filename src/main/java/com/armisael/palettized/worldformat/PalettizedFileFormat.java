package com.armisael.palettized.worldformat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

import javax.annotation.Nullable;

import com.google.common.hash.HashCode;
import com.google.common.hash.Hashing;

/**
 * The bytes of a Palettized file. Numbers are big-endian, and pointers count from the start of the file.
 *
 * <pre>
 *     file     magic 4, version 4, batches, trailer
 *     batch    marker 4, records length 4, records hash 8, records
 *     record   type 1, key 4, stored length 4, raw length 4, zstd frame
 *     trailer  marker 4, pointer to the batch of the index 4, dead bytes 8
 *     index    entry count 4, then for each entry: type 1, key 4, pointer 4, stored length 4, raw hash 16
 * </pre>
 *
 * A record without a payload deletes its key. The hash of a batch is the first 64 bits of murmur3_128, and the raw hash
 * of a payload is the first 128 bits of SHA-256. From the high bits, a key is x in 5 bits, z in 5 bits, an unused bit,
 * the section's y in 5 bits, and the manager's position in the manager names in 16 bits. The records of a file are all
 * of sections, or all of whole columns, whose y bits are 0. The y bits of a {@link LocalColumn} are 0 too.
 */
final class PalettizedFileFormat {

    static final int MAGIC = 0x50414C5A; // PALZ
    static final int HEADER_BYTES = 8;
    static final int BATCH_MARKER = 0x5A424154; // ZBAT
    static final int BATCH_HEADER_BYTES = 16;
    static final int RECORD_HEADER_BYTES = 13;
    static final int RAW_LENGTH_OFFSET = 9;
    static final int TRAILER_MARKER = 0x5A454E44; // ZEND
    static final int TRAILER_BYTES = 16;
    static final long MAX_FILE_BYTES = 1L << Integer.SIZE;
    static final int MAX_MANAGERS = 1 << Short.SIZE;
    static final int SIDE_BITS = 5;
    static final int COLUMNS_PER_SIDE = 1 << SIDE_BITS;

    private static final int PAYLOAD_HASH_BYTES = 16;
    private static final int INDEX_ENTRY_BYTES = 29;
    private static final int COLUMN_SHIFT = 22;
    private static final int SECTION_SHIFT = 16;
    private static final int SECTION_MASK = 0x1F;
    private static final int MANAGER_MASK = 0xFFFF;
    private static final int TYPE_MASK = 0xFF;
    private static final int IN_COLUMN_MASK = (1 << COLUMN_SHIFT) - 1;
    // an order key has the column, the type and the rest of the key from the high bits, so the records of a column are
    // next to each other in a sorted map
    private static final int ORDER_COLUMN_SHIFT = COLUMN_SHIFT + Byte.SIZE;

    private PalettizedFileFormat() {}

    static byte[] encodeHeader(int version) {
        return ByteBuffer.allocate(HEADER_BYTES)
            .putInt(MAGIC)
            .putInt(version)
            .array();
    }

    static long hashBatch(byte[] records) {
        return Hashing.murmur3_128()
            .hashBytes(records)
            .asLong();
    }

    static HashCode hashPayload(byte[] payload) {
        byte[] hash = Hashing.sha256()
            .hashBytes(payload)
            .asBytes();
        return HashCode.fromBytes(Arrays.copyOf(hash, PAYLOAD_HASH_BYTES));
    }

    static int packColumn(int x, int z) {
        return x << SIDE_BITS | z;
    }

    static int getColumnX(int column) {
        return column >> SIDE_BITS;
    }

    static int getColumnZ(int column) {
        return column & COLUMNS_PER_SIDE - 1;
    }

    static long packOrderKey(int column, RecordType type, int manager, int sectionY) {
        return (long) column << ORDER_COLUMN_SHIFT | (long) type.getCode() << COLUMN_SHIFT
            | sectionY << SECTION_SHIFT
            | manager;
    }

    static long packLocalColumnKey(int column) {
        return packOrderKey(column, RecordType.LOCAL_COLUMN, 0, 0);
    }

    static long toOrderKey(RecordType type, int key) {
        return (long) (key >>> COLUMN_SHIFT) << ORDER_COLUMN_SHIFT | (long) type.getCode() << COLUMN_SHIFT
            | key & IN_COLUMN_MASK;
    }

    static int toKey(long orderKey) {
        return getColumn(orderKey) << COLUMN_SHIFT | (int) orderKey & IN_COLUMN_MASK;
    }

    static int getTypeCode(long orderKey) {
        return (int) (orderKey >>> COLUMN_SHIFT) & TYPE_MASK;
    }

    static int getColumn(long orderKey) {
        return (int) (orderKey >>> ORDER_COLUMN_SHIFT);
    }

    static int getManager(long orderKey) {
        return (int) orderKey & MANAGER_MASK;
    }

    static int getSectionY(long orderKey) {
        return (int) orderKey >>> SECTION_SHIFT & SECTION_MASK;
    }

    static <T> SortedMap<Long, T> selectColumn(SortedMap<Long, T> records, int column) {
        return records.subMap((long) column << ORDER_COLUMN_SHIFT, (long) (column + 1) << ORDER_COLUMN_SHIFT);
    }

    static byte[] encodeNames(List<String> names) {
        List<byte[]> encoded = new ArrayList<>();
        int bytes = Integer.BYTES;
        for (String name : names) {
            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            encoded.add(nameBytes);
            bytes += Integer.BYTES + nameBytes.length;
        }
        ByteBuffer payload = ByteBuffer.allocate(bytes)
            .putInt(names.size());
        for (byte[] nameBytes : encoded) {
            payload.putInt(nameBytes.length)
                .put(nameBytes);
        }
        return payload.array();
    }

    static List<String> decodeNames(byte[] payloadBytes) {
        ByteBuffer payload = ByteBuffer.wrap(payloadBytes);
        int count = payload.getInt();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            byte[] nameBytes = new byte[payload.getInt()];
            payload.get(nameBytes);
            names.add(new String(nameBytes, StandardCharsets.UTF_8));
        }
        return names;
    }

    static byte[] encodeIndex(Map<Long, RecordLocation> records, @Nullable RecordLocation names) {
        int count = records.size() + (names != null ? 1 : 0);
        ByteBuffer payload = ByteBuffer.allocate(Integer.BYTES + count * INDEX_ENTRY_BYTES)
            .putInt(count);
        if (names != null) {
            putIndexEntry(payload, RecordType.MANAGER_NAMES.getCode(), 0, names);
        }
        for (Map.Entry<Long, RecordLocation> record : records.entrySet()) {
            putIndexEntry(payload, getTypeCode(record.getKey()), toKey(record.getKey()), record.getValue());
        }
        return payload.array();
    }

    private static void putIndexEntry(ByteBuffer payload, int typeCode, int key, RecordLocation location) {
        payload.put((byte) typeCode)
            .putInt(key)
            .putInt((int) location.start())
            .putInt(location.size() - RECORD_HEADER_BYTES)
            .put(
                location.hash()
                    .asBytes());
    }

    /** Puts each entry into {@code records}, and returns the location of the manager names. */
    @Nullable
    static RecordLocation decodeIndex(byte[] payloadBytes, Map<Long, RecordLocation> records) throws IOException {
        ByteBuffer payload = ByteBuffer.wrap(payloadBytes);
        int count = payload.getInt();
        RecordLocation names = null;
        for (int i = 0; i < count; i++) {
            RecordType type = RecordType.findByCode(payload.get());
            int key = payload.getInt();
            long start = Integer.toUnsignedLong(payload.getInt());
            int size = RECORD_HEADER_BYTES + payload.getInt();
            byte[] hash = new byte[PAYLOAD_HASH_BYTES];
            payload.get(hash);
            RecordLocation location = new RecordLocation(start, size, HashCode.fromBytes(hash));
            if (type == RecordType.MANAGER_NAMES) {
                names = location;
            } else {
                records.put(toOrderKey(type, key), location);
            }
        }
        return names;
    }
}
