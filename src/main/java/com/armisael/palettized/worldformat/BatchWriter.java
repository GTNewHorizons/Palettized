package com.armisael.palettized.worldformat;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.armisael.palettized.config.WorldFormatConfig;
import com.github.luben.zstd.Zstd;
import com.google.common.hash.HashCode;

/** Collects the records of one batch that starts at {@code start} of a Palettized file. */
final class BatchWriter {

    private final long start;
    private final ByteArrayOutputStream records = new ByteArrayOutputStream();
    private final Map<Long, RecordLocation> written = new LinkedHashMap<>();
    // the record that deletes each key
    private final Map<Long, RecordLocation> deleted = new LinkedHashMap<>();
    @Nullable
    private RecordLocation names;

    BatchWriter(long start) {
        this.start = start;
    }

    void addPayload(long orderKey, byte[] payload, HashCode hash) {
        written.put(
            orderKey,
            append(PalettizedFileFormat.getTypeCode(orderKey), PalettizedFileFormat.toKey(orderKey), payload, hash));
    }

    void addNames(byte[] payload) {
        names = append(RecordType.MANAGER_NAMES.getCode(), 0, payload, PalettizedFileFormat.hashPayload(payload));
    }

    RecordLocation addIndex(byte[] payload) {
        return append(RecordType.INDEX.getCode(), 0, payload, PalettizedFileFormat.hashPayload(payload));
    }

    void addGroup(List<GroupPayload.Member> members) {
        byte[] payload = GroupPayload.encode(members);
        byte[] frame = Zstd.compress(payload, WorldFormatConfig.compactionZstdLevel);
        RecordGroup group = new RecordGroup(
            nextStart(),
            PalettizedFileFormat.RECORD_HEADER_BYTES + frame.length,
            members.size());
        writeRecord(RecordType.GROUP.getCode(), 0, frame, payload.length);
        for (GroupPayload.Member member : members) {
            written.put(
                member.orderKey,
                RecordLocation.createMember(group, member.payload.length, payload.length, member.hash));
        }
    }

    void addGroupCopy(byte[] record, int memberCount, Map<Long, RecordLocation> members) {
        RecordGroup group = new RecordGroup(nextStart(), record.length, memberCount);
        records.write(record, 0, record.length);
        for (Map.Entry<Long, RecordLocation> member : members.entrySet()) {
            RecordLocation location = member.getValue();
            written.put(member.getKey(), new RecordLocation(group.start(), location.size(), location.hash(), group));
        }
    }

    /** Adds a record that throws {@link DamagedRecordException} when it is read, also after a scan of the file. */
    void addDamaged(long orderKey) {
        final int RAW_LENGTH = 1;
        byte[] damagedFrame = new byte[1];
        written.put(
            orderKey,
            appendRecord(
                PalettizedFileFormat.getTypeCode(orderKey),
                PalettizedFileFormat.toKey(orderKey),
                damagedFrame,
                RAW_LENGTH,
                PalettizedFileFormat.hashPayload(damagedFrame)));
    }

    void addDeletion(long orderKey) {
        byte[] empty = new byte[0];
        deleted.put(
            orderKey,
            appendRecord(
                PalettizedFileFormat.getTypeCode(orderKey),
                PalettizedFileFormat.toKey(orderKey),
                empty,
                0,
                PalettizedFileFormat.hashPayload(empty)));
    }

    /** Adds a stored record as it is, for a compaction. */
    void addCopy(long orderKey, byte[] record, HashCode hash) {
        RecordLocation location = new RecordLocation(nextStart(), record.length, hash);
        records.write(record, 0, record.length);
        written.put(orderKey, location);
    }

    private RecordLocation append(int typeCode, int key, byte[] payload, HashCode hash) {
        byte[] frame = Zstd.compress(payload, WorldFormatConfig.saveZstdLevel);
        return appendRecord(typeCode, key, frame, payload.length, hash);
    }

    private RecordLocation appendRecord(int typeCode, int key, byte[] frame, int rawLength, HashCode hash) {
        RecordLocation location = new RecordLocation(
            nextStart(),
            PalettizedFileFormat.RECORD_HEADER_BYTES + frame.length,
            hash);
        writeRecord(typeCode, key, frame, rawLength);
        return location;
    }

    private void writeRecord(int typeCode, int key, byte[] frame, int rawLength) {
        byte[] header = ByteBuffer.allocate(PalettizedFileFormat.RECORD_HEADER_BYTES)
            .put((byte) typeCode)
            .putInt(key)
            .putInt(frame.length)
            .putInt(rawLength)
            .array();
        records.write(header, 0, header.length);
        records.write(frame, 0, frame.length);
    }

    private long nextStart() {
        return start + PalettizedFileFormat.BATCH_HEADER_BYTES + records.size();
    }

    long getStart() {
        return start;
    }

    boolean isEmpty() {
        return records.size() == 0;
    }

    Map<Long, RecordLocation> getWritten() {
        return written;
    }

    Map<Long, RecordLocation> getDeleted() {
        return deleted;
    }

    @Nullable
    RecordLocation getNames() {
        return names;
    }

    byte[] toBytes() {
        byte[] recordBytes = records.toByteArray();
        return ByteBuffer.allocate(PalettizedFileFormat.BATCH_HEADER_BYTES + recordBytes.length)
            .putInt(PalettizedFileFormat.BATCH_MARKER)
            .putInt(recordBytes.length)
            .putLong(PalettizedFileFormat.hashBatch(recordBytes))
            .put(recordBytes)
            .array();
    }
}
