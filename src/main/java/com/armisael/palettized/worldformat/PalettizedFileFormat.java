package com.armisael.palettized.worldformat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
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
 *     index    group count 4, then for each group: pointer 4, stored length 4, member count 4,
 *              entry count 4, then for each entry: type 1, key 4, pointer 4, stored length 4, raw hash 16
 * </pre>
 *
 * The index entry of a record in a {@link GroupPayload} has {@link #GROUPED} in the type. The pointer of such an entry
 * is the position of the group in the index, and the stored length is the record's share of the size of the group.
 *
 * <p>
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
    private static final int INDEX_GROUP_BYTES = 12;
    private static final int GROUPED = 0x80;
    private static final int GROUP_SIDE_BITS = 2;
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
        return packOrderKey(column, type.getCode(), manager, sectionY);
    }

    private static long packOrderKey(int column, int typeCode, int manager, int sectionY) {
        return (long) column << ORDER_COLUMN_SHIFT | (long) typeCode << COLUMN_SHIFT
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

    static long toGroupKey(long orderKey) {
        int column = getColumn(orderKey);
        int area = packColumn(getColumnX(column) >> GROUP_SIDE_BITS, getColumnZ(column) >> GROUP_SIDE_BITS);
        return packOrderKey(area, getTypeCode(orderKey), getManager(orderKey), 0);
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
        Map<RecordGroup, Integer> groups = new HashMap<>();
        List<RecordGroup> groupList = new ArrayList<>();
        for (RecordLocation location : records.values()) {
            if (location.group() != null && !groups.containsKey(location.group())) {
                groups.put(location.group(), groupList.size());
                groupList.add(location.group());
            }
        }
        ByteBuffer payload = ByteBuffer
            .allocate(2 * Integer.BYTES + groupList.size() * INDEX_GROUP_BYTES + count * INDEX_ENTRY_BYTES)
            .putInt(groupList.size());
        for (RecordGroup group : groupList) {
            payload.putInt((int) group.start())
                .putInt(group.size() - RECORD_HEADER_BYTES)
                .putInt(group.memberCount());
        }
        payload.putInt(count);
        if (names != null) {
            putIndexEntry(payload, RecordType.MANAGER_NAMES.getCode(), 0, names, groups);
        }
        for (Map.Entry<Long, RecordLocation> record : records.entrySet()) {
            putIndexEntry(payload, getTypeCode(record.getKey()), toKey(record.getKey()), record.getValue(), groups);
        }
        return payload.array();
    }

    private static void putIndexEntry(ByteBuffer payload, int typeCode, int key, RecordLocation location,
        Map<RecordGroup, Integer> groups) {
        boolean isGrouped = location.group() != null;
        payload.put((byte) (isGrouped ? typeCode | GROUPED : typeCode))
            .putInt(key)
            .putInt(isGrouped ? groups.get(location.group()) : (int) location.start())
            .putInt(isGrouped ? location.size() : location.size() - RECORD_HEADER_BYTES)
            .put(
                location.hash()
                    .asBytes());
    }

    /** Puts each entry into {@code records}, and returns the location of the manager names. */
    @Nullable
    static RecordLocation decodeIndex(byte[] payloadBytes, Map<Long, RecordLocation> records) throws IOException {
        ByteBuffer payload = ByteBuffer.wrap(payloadBytes);
        List<RecordGroup> groups = new ArrayList<>();
        int groupCount = payload.getInt();
        for (int i = 0; i < groupCount; i++) {
            long start = Integer.toUnsignedLong(payload.getInt());
            groups.add(new RecordGroup(start, RECORD_HEADER_BYTES + payload.getInt(), payload.getInt()));
        }
        int count = payload.getInt();
        RecordLocation names = null;
        for (int i = 0; i < count; i++) {
            int typeCode = payload.get() & TYPE_MASK;
            RecordType type = RecordType.findByCode(typeCode & ~GROUPED);
            int key = payload.getInt();
            int pointer = payload.getInt();
            int length = payload.getInt();
            byte[] hashBytes = new byte[PAYLOAD_HASH_BYTES];
            payload.get(hashBytes);
            HashCode hash = HashCode.fromBytes(hashBytes);
            RecordLocation location;
            if ((typeCode & GROUPED) != 0) {
                RecordGroup group = groups.get(pointer);
                location = new RecordLocation(group.start(), length, hash, group);
            } else {
                location = new RecordLocation(Integer.toUnsignedLong(pointer), RECORD_HEADER_BYTES + length, hash);
            }
            if (type == RecordType.MANAGER_NAMES) {
                names = location;
            } else {
                records.put(toOrderKey(type, key), location);
            }
        }
        return names;
    }
}
