package com.armisael.palettized.worldformat;

import java.io.IOException;

import com.github.bsideup.jabel.Desugar;
import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdException;
import com.google.common.hash.HashCode;

/** A record as {@link PalettizedFile#read} returns it. Decompressing a payload doesn't need the lock of the file. */
@Desugar
public record StoredRecord(RecordKey key, Payload payload) {

    /** @throws IOException if the record is damaged */
    public byte[] decompress() throws IOException {
        return payload.decompress();
    }

    static byte[] decompress(byte[] frame, int rawLength, HashCode hash) throws DamagedRecordException {
        byte[] payload = decompressUnchecked(frame, rawLength);
        if (!PalettizedFileFormat.hashPayload(payload)
            .equals(hash)) {
            throw new DamagedRecordException("Payload of " + rawLength + " bytes doesn't match its hash");
        }
        return payload;
    }

    /** Returns the payload without a check of its hash. */
    static byte[] decompressUnchecked(byte[] frame, int rawLength) throws DamagedRecordException {
        // a damaged length could ask for an array of 2 GiB. The frame has the length too
        if (Zstd.getFrameContentSize(frame) != rawLength) {
            throw new DamagedRecordException(
                "Payload length " + rawLength
                    + " (expected "
                    + Zstd.getFrameContentSize(frame)
                    + " by the zstd frame)");
        }
        try {
            return Zstd.decompress(frame, rawLength);
        } catch (ZstdException exception) {
            throw new DamagedRecordException("Zstd frame of " + frame.length + " bytes doesn't decompress", exception);
        }
    }

    interface Payload {

        byte[] decompress() throws IOException;
    }
}
