package com.armisael.palettized.worldformat;

import javax.annotation.Nullable;

import com.github.bsideup.jabel.Desugar;
import com.google.common.hash.HashCode;

/**
 * Where a record is in a Palettized file.
 *
 * @param start the start of the record, or of the group that has the record
 * @param size  the bytes of the record with its header, or its share of the bytes of the group
 * @param hash  the hash of the uncompressed payload
 */
@Desugar
record RecordLocation(long start, int size, HashCode hash, @Nullable RecordGroup group) {

    RecordLocation(long start, int size, HashCode hash) {
        this(start, size, hash, null);
    }

    static RecordLocation createMember(RecordGroup group, int memberLength, int groupLength, HashCode hash) {
        int share = (int) ((long) group.size() * memberLength / groupLength);
        return new RecordLocation(group.start(), share, hash, group);
    }

    long end() {
        return start + size;
    }

    /** Only for a record that isn't in a group. */
    RecordLocation moveBy(long distance) {
        return new RecordLocation(start + distance, size, hash);
    }
}
