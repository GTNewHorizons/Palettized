package com.armisael.palettized.worldformat;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.github.bsideup.jabel.Desugar;
import com.google.common.hash.HashCode;

/**
 * The payload of a {@link RecordType#GROUP} record: the payloads of up to 4 by 4 columns that have the same type and
 * manager. Payloads of neighboring columns are similar, so one zstd frame for all of them is smaller than a frame for
 * each.
 *
 * <pre>
 *     payload  member count 4, then for each member: type 1, key 4, length 4, then the payload of each member
 * </pre>
 */
final class GroupPayload {

    private static final int MEMBER_HEADER_BYTES = 9;

    private final int rawLength;
    @Nullable
    private byte[] frame;
    @Nullable
    private byte[] payload;
    @Nullable
    private Map<Long, Slice> members;

    GroupPayload(byte[] frame, int rawLength) {
        this.frame = frame;
        this.rawLength = rawLength;
    }

    static byte[] encode(List<Member> members) {
        int bytes = Integer.BYTES;
        for (Member member : members) {
            bytes += MEMBER_HEADER_BYTES + member.payload.length;
        }
        ByteBuffer payload = ByteBuffer.allocate(bytes)
            .putInt(members.size());
        for (Member member : members) {
            payload.put((byte) PalettizedFileFormat.getTypeCode(member.orderKey))
                .putInt(PalettizedFileFormat.toKey(member.orderKey))
                .putInt(member.payload.length);
        }
        for (Member member : members) {
            payload.put(member.payload);
        }
        return payload.array();
    }

    int getRawLength() {
        return rawLength;
    }

    /** Returns a copy of the member's payload. The caller checks the hash. */
    byte[] get(long orderKey) throws DamagedRecordException {
        Slice slice = getMembers().get(orderKey);
        if (slice == null) {
            throw new DamagedRecordException("Group of " + members.size() + " records without the record " + orderKey);
        }
        byte[] member = new byte[slice.length()];
        System.arraycopy(payload, slice.offset(), member, 0, member.length);
        return member;
    }

    /** Returns the members by order key. */
    synchronized Map<Long, Slice> getMembers() throws DamagedRecordException {
        if (members == null) {
            payload = StoredRecord.decompressUnchecked(frame, rawLength);
            members = readMembers(payload);
            frame = null;
        }
        return members;
    }

    private static Map<Long, Slice> readMembers(byte[] payload) throws DamagedRecordException {
        Map<Long, Slice> members = new LinkedHashMap<>();
        ByteBuffer headers = ByteBuffer.wrap(payload);
        try {
            int count = headers.getInt();
            long offset = Integer.BYTES + (long) count * MEMBER_HEADER_BYTES;
            for (int i = 0; i < count; i++) {
                RecordType type = RecordType.findByCode(headers.get());
                long orderKey = PalettizedFileFormat.toOrderKey(type, headers.getInt());
                int length = headers.getInt();
                if (length < 0 || offset + length > payload.length) {
                    throw new DamagedRecordException(
                        "Group member of " + length + " bytes (expected up to " + (payload.length - offset) + ")");
                }
                members.put(orderKey, new Slice((int) offset, length));
                offset += length;
            }
        } catch (DamagedRecordException exception) {
            throw exception;
        } catch (IOException | BufferUnderflowException exception) {
            throw new DamagedRecordException("Group of " + payload.length + " bytes has damaged headers", exception);
        }
        return members;
    }

    @Desugar
    record Slice(int offset, int length) {}

    static final class Member {

        final long orderKey;
        final byte[] payload;
        final HashCode hash;

        Member(long orderKey, byte[] payload, HashCode hash) {
            this.orderKey = orderKey;
            this.payload = payload;
            this.hash = hash;
        }
    }
}
