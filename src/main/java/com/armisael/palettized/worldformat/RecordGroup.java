package com.armisael.palettized.worldformat;

import com.github.bsideup.jabel.Desugar;

/**
 * Where a {@link RecordType#GROUP} record is in a Palettized file. {@link GroupPayload} has the payload.
 *
 * @param size        the bytes of the record with its header
 * @param memberCount the members at the time of the write, with those that a later write replaced
 */
@Desugar
record RecordGroup(long start, int size, int memberCount) {}
