package com.armisael.palettized.worldformat;

import java.io.IOException;

/** A record was read from the file, but its payload is damaged. A failed read is a plain {@link IOException}. */
public final class DamagedRecordException extends IOException {

    DamagedRecordException(String message) {
        super(message);
    }

    DamagedRecordException(String message, Throwable cause) {
        super(message, cause);
    }
}
