package com.armisael.palettized.worldformat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.annotation.Nullable;

/**
 * Copies the live records of a file into a new file, and packs the records of each area of neighboring columns into
 * groups. A group whose members are all live is copied as it is. In an area with changes, a small group is packed again
 * with the changes, so an area doesn't collect small groups.
 */
final class GroupedCopy {

    // a larger payload is in a group alone
    static final int MAX_GROUP_BYTES = 1 << 18;
    private static final int MAX_SMALL_GROUP_BYTES = MAX_GROUP_BYTES / 2;

    private final RandomAccessFile source;
    @Nullable
    private final byte[] loadedSource;
    private final OutputStream target;
    private final long newRecordsStart;
    private final Map<Long, RecordLocation> copied = new HashMap<>();
    private final List<GroupPayload.Member> members = new ArrayList<>();
    private int memberBytes;
    private BatchWriter batch;
    private boolean hasDamagedRecord;

    /**
     * @param newRecordsStart the records from this position of the source are copied without a group, because recently
     *                        written records are likely to change again
     */
    GroupedCopy(RandomAccessFile source, OutputStream target, long start, long newRecordsStart) throws IOException {
        final int MAX_LOADED_BYTES = 1 << 24;
        this.source = source;
        this.loadedSource = source.length() <= MAX_LOADED_BYTES ? new byte[(int) source.length()] : null;
        if (loadedSource != null) {
            source.seek(0);
            source.readFully(loadedSource);
        }
        this.target = target;
        this.batch = new BatchWriter(start);
        this.newRecordsStart = newRecordsStart;
    }

    /** Copies the records, and returns the position after the last batch. */
    long copy(SortedMap<Long, RecordLocation> live) throws IOException {
        SortedMap<Long, SortedMap<Long, RecordLocation>> areas = new TreeMap<>();
        for (Map.Entry<Long, RecordLocation> record : live.entrySet()) {
            areas.computeIfAbsent(PalettizedFileFormat.toGroupKey(record.getKey()), key -> new TreeMap<>())
                .put(record.getKey(), record.getValue());
        }
        for (SortedMap<Long, RecordLocation> records : areas.values()) {
            copyArea(records);
            // a scan skips a damaged batch. Write a batch for each area, so the scan loses one area
            writeBatch();
        }
        return batch.getStart();
    }

    Map<Long, RecordLocation> getCopied() {
        return copied;
    }

    boolean hasDamagedRecord() {
        return hasDamagedRecord;
    }

    private void copyArea(SortedMap<Long, RecordLocation> records) throws IOException {
        Map<RecordGroup, Map<Long, RecordLocation>> groups = new HashMap<>();
        for (Map.Entry<Long, RecordLocation> record : records.entrySet()) {
            RecordGroup group = record.getValue()
                .group();
            if (group != null) {
                groups.computeIfAbsent(group, key -> new HashMap<>())
                    .put(record.getKey(), record.getValue());
            }
        }
        boolean isChanged = isChanged(records.values(), groups);

        Set<RecordGroup> copiedGroups = new HashSet<>();
        RecordGroup loadedGroup = null;
        byte[] loadedRecord = null;
        GroupPayload loaded = null;
        for (Map.Entry<Long, RecordLocation> record : records.entrySet()) {
            long orderKey = record.getKey();
            RecordLocation location = record.getValue();
            RecordGroup group = location.group();
            if (group == null) {
                copyUngrouped(orderKey, location);
                continue;
            }
            if (copiedGroups.contains(group)) {
                continue;
            }

            if (!group.equals(loadedGroup)) {
                loadedGroup = group;
                loadedRecord = readRecord(group.start(), group.size());
                loaded = StoredRecord.parseGroup(loadedRecord);
            }

            Map<Long, RecordLocation> liveMembers = groups.get(group);
            boolean isSmall = loaded.getRawLength() <= MAX_SMALL_GROUP_BYTES;
            if (isWhole(group, liveMembers) && !(isChanged && isSmall) && isIntact(loaded, liveMembers)) {
                batch.addGroupCopy(loadedRecord, group.memberCount(), liveMembers);
                copiedGroups.add(group);
                continue;
            }
            byte[] payload;
            try {
                payload = StoredRecord.checkHash(loaded.get(orderKey), location.hash());
            } catch (DamagedRecordException exception) {
                addDamaged(orderKey);
                continue;
            }
            pack(orderKey, payload, location);
        }
        writeGroup();
    }

    /** Returns whether the area has a group with dead members, or a record that isn't in a group and isn't new. */
    private boolean isChanged(Iterable<RecordLocation> records, Map<RecordGroup, Map<Long, RecordLocation>> groups) {
        for (Map.Entry<RecordGroup, Map<Long, RecordLocation>> group : groups.entrySet()) {
            if (!isWhole(group.getKey(), group.getValue())) {
                return true;
            }
        }
        for (RecordLocation location : records) {
            if (location.group() == null && !isNew(location)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWhole(RecordGroup group, Map<Long, RecordLocation> liveMembers) {
        return liveMembers.size() == group.memberCount();
    }

    private boolean isNew(RecordLocation location) {
        return location.start() >= newRecordsStart;
    }

    private void copyUngrouped(long orderKey, RecordLocation location) throws IOException {
        byte[] record = readRecord(location.start(), location.size());
        byte[] payload;
        try {
            payload = StoredRecord.decompress(record, location.hash());
        } catch (DamagedRecordException exception) {
            addDamaged(orderKey);
            return;
        }
        if (isNew(location)) {
            batch.addCopy(orderKey, record, location.hash());
        } else {
            pack(orderKey, payload, location);
        }
    }

    // a scan computes each hash from the stored payload. A copy of the damaged payload would read as valid after a scan
    private void addDamaged(long orderKey) {
        batch.addDamaged(orderKey);
        hasDamagedRecord = true;
    }

    private static boolean isIntact(GroupPayload group, Map<Long, RecordLocation> liveMembers) {
        try {
            for (Map.Entry<Long, RecordLocation> member : liveMembers.entrySet()) {
                StoredRecord.checkHash(
                    group.get(member.getKey()),
                    member.getValue()
                        .hash());
            }
            return true;
        } catch (DamagedRecordException exception) {
            return false;
        }
    }

    private void pack(long orderKey, byte[] payload, RecordLocation location) {
        if (memberBytes + payload.length > MAX_GROUP_BYTES) {
            writeGroup();
        }
        members.add(new GroupPayload.Member(orderKey, payload, location.hash()));
        memberBytes += payload.length;
    }

    private void writeGroup() {
        if (members.isEmpty()) {
            return;
        }
        batch.addGroup(members);
        members.clear();
        memberBytes = 0;
    }

    private byte[] readRecord(long start, int size) throws IOException {
        if (loadedSource != null) {
            return Arrays.copyOfRange(loadedSource, (int) start, (int) start + size);
        }
        byte[] record = new byte[size];
        source.seek(start);
        source.readFully(record);
        return record;
    }

    private void writeBatch() throws IOException {
        if (batch.isEmpty()) {
            return;
        }
        byte[] bytes = batch.toBytes();
        target.write(bytes);
        copied.putAll(batch.getWritten());
        batch = new BatchWriter(batch.getStart() + bytes.length);
    }
}
