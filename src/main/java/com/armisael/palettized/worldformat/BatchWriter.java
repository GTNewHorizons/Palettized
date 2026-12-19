package com.armisael.palettized.worldformat;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.github.luben.zstd.Zstd;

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

    void addPayload(long orderKey, byte[] payload, long hash) {
        written.put(
            orderKey,
            append(PalettizedFileFormat.getTypeCode(orderKey), PalettizedFileFormat.toKey(orderKey), payload, hash));
    }

    void addNames(byte[] payload) {
        names = append(RecordType.MANAGER_NAMES.getCode(), 0, payload, PalettizedFileFormat.hash(payload));
    }

    RecordLocation addIndex(byte[] payload) {
        return append(RecordType.INDEX.getCode(), 0, payload, PalettizedFileFormat.hash(payload));
    }

    void addDeletion(long orderKey) {
        deleted.put(
            orderKey,
            appendRecord(
                PalettizedFileFormat.getTypeCode(orderKey),
                PalettizedFileFormat.toKey(orderKey),
                new byte[0],
                0,
                0));
    }

    /** Adds a stored record as it is, for a compaction. */
    void addCopy(long orderKey, byte[] record, long hash) {
        RecordLocation location = new RecordLocation(nextStart(), record.length, hash);
        records.write(record, 0, record.length);
        written.put(orderKey, location);
    }

    private RecordLocation append(int typeCode, int key, byte[] payload, long hash) {
        return appendRecord(typeCode, key, Zstd.compress(payload), payload.length, hash);
    }

    private RecordLocation appendRecord(int typeCode, int key, byte[] frame, int rawLength, long hash) {
        RecordLocation location = new RecordLocation(
            nextStart(),
            PalettizedFileFormat.RECORD_HEADER_BYTES + frame.length,
            hash);
        byte[] header = ByteBuffer.allocate(PalettizedFileFormat.RECORD_HEADER_BYTES)
            .put((byte) typeCode)
            .putInt(key)
            .putInt(frame.length)
            .putInt(rawLength)
            .putLong(hash)
            .array();
        records.write(header, 0, header.length);
        records.write(frame, 0, frame.length);
        return location;
    }

    private long nextStart() {
        return start + PalettizedFileFormat.BATCH_HEADER_BYTES + records.size();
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
            .putLong(PalettizedFileFormat.hash(recordBytes))
            .put(recordBytes)
            .array();
    }
}
