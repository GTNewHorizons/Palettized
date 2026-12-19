package com.armisael.palettized.worldformat;

import javax.annotation.Nullable;

import com.github.bsideup.jabel.Desugar;

/**
 * What a record of one chunk column has.
 *
 * @param manager  the ChunkAPI manager of a {@link RecordType#MANAGER_DATA} record, and null for the other types
 * @param sectionY the section in the file from 0 to 31, or {@link #WHOLE_COLUMN}
 */
@Desugar
public record RecordKey(RecordType type, @Nullable String manager, int sectionY) {

    public static final int WHOLE_COLUMN = -1;
    public static final RecordKey COLUMN = new RecordKey(RecordType.COLUMN, null, WHOLE_COLUMN);

    public boolean isWholeColumn() {
        return sectionY == WHOLE_COLUMN;
    }

    public static RecordKey createTerrain(int sectionY) {
        return new RecordKey(RecordType.TERRAIN, null, sectionY);
    }

    public static RecordKey createContents(int sectionY) {
        return new RecordKey(RecordType.CONTENTS, null, sectionY);
    }

    public static RecordKey createManagerData(String manager, int sectionY) {
        return new RecordKey(RecordType.MANAGER_DATA, manager, sectionY);
    }
}
