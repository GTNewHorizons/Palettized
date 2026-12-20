package com.armisael.palettized.worldformat;

import java.util.Map;
import java.util.function.Predicate;

import com.github.bsideup.jabel.Desugar;
import com.google.common.collect.ImmutableMap;

/**
 * {@code ColumnWrite} has the arguments of {@link PalettizedFile#write(int, int, Map, Predicate)} for one column, so
 * that {@link PalettizedFile#write(java.util.List)} can write several columns in one batch.
 */
@Desugar
public record ColumnWrite(int x, int z, Map<RecordKey, byte[]> payloads, Predicate<RecordKey> replaced) {

    public ColumnWrite {
        payloads = ImmutableMap.copyOf(payloads);
    }
}
