package com.armisael.palettized.worldformat;

import com.github.bsideup.jabel.Desugar;
import com.google.common.hash.HashCode;

/**
 * Where a record is in a Palettized file.
 *
 * @param size the bytes of the record with its header
 * @param hash the hash of the uncompressed payload
 */
@Desugar
record RecordLocation(long start, int size, HashCode hash) {

    long end() {
        return start + size;
    }

    RecordLocation moveBy(long distance) {
        return new RecordLocation(start + distance, size, hash);
    }
}
