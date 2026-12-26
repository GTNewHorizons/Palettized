package com.armisael.palettized.worldformat;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The payload of a {@link RecordType#LOCAL_COLUMN} record: the tags of each section of one column in a zone file. The
 * tags of the sections are often the same, so they compress well together.
 *
 * <pre>
 *     payload  a bit for each section with tags 4, then for each of them from the lowest: length 4, tags
 * </pre>
 */
final class LocalColumn {

    private LocalColumn() {}

    /** @param tags the tags of each section by its y in the zone */
    static byte[] encode(SortedMap<Integer, byte[]> tags) {
        int sections = 0;
        int bytes = Integer.BYTES;
        for (Map.Entry<Integer, byte[]> section : tags.entrySet()) {
            sections |= 1 << section.getKey();
            bytes += Integer.BYTES + section.getValue().length;
        }
        ByteBuffer payload = ByteBuffer.allocate(bytes)
            .putInt(sections);
        for (byte[] sectionTags : tags.values()) {
            payload.putInt(sectionTags.length)
                .put(sectionTags);
        }
        return payload.array();
    }

    /** Returns the tags of each section by its y in the zone. */
    static SortedMap<Integer, byte[]> decode(byte[] payloadBytes) {
        ByteBuffer payload = ByteBuffer.wrap(payloadBytes);
        int sections = payload.getInt();
        SortedMap<Integer, byte[]> tags = new TreeMap<>();
        for (int y = 0; y < Integer.SIZE; y++) {
            if ((sections >>> y & 1) != 0) {
                byte[] sectionTags = new byte[payload.getInt()];
                payload.get(sectionTags);
                tags.put(y, sectionTags);
            }
        }
        return tags;
    }
}
