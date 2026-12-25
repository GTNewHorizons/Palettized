package com.armisael.palettized.worldformat;

import java.io.IOException;

/** The kinds of record in a Palettized file. A record has the code of its type. */
public enum RecordType {

    COLUMN(1),
    TERRAIN(2),
    CONTENTS(3),
    MANAGER_DATA(4),
    MANAGER_NAMES(5),
    INDEX(6),
    LOCAL_COLUMN(7),
    GROUP(8);

    private final int code;

    RecordType(int code) {
        this.code = code;
    }

    int getCode() {
        return code;
    }

    static RecordType findByCode(int code) throws IOException {
        for (RecordType type : values()) {
            if (type.code == code) {
                return type;
            }
        }
        throw new IOException("Record type " + code + " (expected 1 to " + values().length + ")");
    }
}
