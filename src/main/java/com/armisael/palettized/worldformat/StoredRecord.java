package com.armisael.palettized.worldformat;

import java.io.IOException;

import com.github.bsideup.jabel.Desugar;
import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdException;

/** A record as {@link PalettizedFile#read} returns it. Decompressing a payload doesn't need the lock of the file. */
@Desugar
public record StoredRecord(RecordKey key, ZstdFrame frame, long hash) {

    /** @throws IOException if the record is damaged */
    public byte[] decompress() throws IOException {
        byte[] payload = decompress(frame.bytes, frame.rawLength, hash);
        if (key.type() == RecordType.LOCAL_COLUMN) {
            return LocalColumn.decode(payload)
                .get(key.sectionY());
        }
        return payload;
    }

    static byte[] decompress(byte[] frame, int rawLength, long hash) throws IOException {
        // a damaged length could ask for an array of 2 GiB. The frame has the length too
        if (Zstd.getFrameContentSize(frame) != rawLength) {
            throw new IOException(
                "Payload length " + rawLength
                    + " (expected "
                    + Zstd.getFrameContentSize(frame)
                    + " by the zstd frame)");
        }
        byte[] payload;
        try {
            payload = Zstd.decompress(frame, rawLength);
        } catch (ZstdException exception) {
            throw new IOException("Zstd frame of " + frame.length + " bytes doesn't decompress", exception);
        }
        if (PalettizedFileFormat.hash(payload) != hash) {
            throw new IOException("Payload of " + rawLength + " bytes doesn't match its hash");
        }
        return payload;
    }

    /** A compressed payload with its uncompressed length. */
    static final class ZstdFrame {

        final byte[] bytes;
        final int rawLength;

        ZstdFrame(byte[] bytes, int rawLength) {
            this.bytes = bytes;
            this.rawLength = rawLength;
        }
    }
}
