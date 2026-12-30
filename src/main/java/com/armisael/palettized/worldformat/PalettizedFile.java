package com.armisael.palettized.worldformat;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.SyncFailedException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.config.WorldFormatConfig;
import com.armisael.palettized.section.PalettizedBlockManager;
import com.github.bsideup.jabel.Desugar;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.hash.HashCode;

/**
 * A file with the records of 32 by 32 chunk columns. {@link PalettizedFileFormat} has the bytes.
 *
 * <p>
 * A write appends one batch, and the index in memory has the newest record of each key. {@link #close} appends the
 * index and a trailer. {@link #open} reads the two, or scans the batches of a file that doesn't end in a valid trailer.
 *
 * <p>
 * Any thread may call these methods. The lock is this object. {@link #compact} copies the records into groups without
 * the lock, so reads and writes go on during the copy.
 */
public final class PalettizedFile implements Closeable {

    private static final int MAX_LOCAL_COLUMNS = 256;
    // the groups used last, of all files. Groups of two files can be equal. weakKeys() compares the keys by identity
    private static final Cache<RecordGroup, GroupPayload> LOADED_GROUPS = CacheBuilder.newBuilder()
        .weakKeys()
        .maximumWeight(WorldFormatConfig.getGroupCacheBytes())
        .weigher((RecordGroup group, GroupPayload payload) -> Math.max(group.size(), payload.getRawLength()))
        .build();

    private final Path path;
    private final boolean hasSections;
    private final Set<String> installedManagers;
    private RandomAccessFile file;
    // the next batch starts here
    private long end;
    private SortedMap<Long, RecordLocation> index = new TreeMap<>();
    private List<String> managerNames = new ArrayList<>();
    @Nullable
    private RecordLocation namesLocation;
    private long liveBytes;
    private long deadBytes;
    // the records of managers that aren't installed. They count as dead
    private long uninstalledBytes;
    // the index batch and the trailer at the end of the file. The next write makes them dead
    private long closingBytes;
    private volatile boolean needsIndex;
    private boolean needsFlush;
    private boolean hasNewRecords;
    private long newRecordsStart;
    private final Object flushLock = new Object();
    // the tags of each section by column, for the columns used last
    private final Cache<Integer, SortedMap<Integer, byte[]>> localColumns = CacheBuilder.newBuilder()
        .maximumSize(MAX_LOCAL_COLUMNS)
        .build();
    // the locations of damaged records. readOrMarkDamaged() adds a location without the lock of the file
    private final Set<RecordLocation> damagedRecords = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;
    // the number of records in `index`, for a read without the lock
    private volatile int recordCount;

    private PalettizedFile(Path path, boolean hasSections, Set<String> installedManagers) throws IOException {
        this.path = path;
        this.hasSections = hasSections;
        this.installedManagers = installedManagers;
        this.file = new RandomAccessFile(path.toFile(), "rw");
    }

    /**
     * Opens the file, or creates the file when it doesn't exist.
     *
     * @param hasSections       whether each record of the file is of one section, or of a whole column
     * @param installedManagers the names of the installed ChunkAPI managers
     * @throws IOException if the file is of another version, or isn't a Palettized file
     */
    public static PalettizedFile open(Path path, boolean hasSections, Set<String> installedManagers)
        throws IOException {
        recoverCompactedFile(path, hasSections, installedManagers);
        PalettizedFile palettizedFile = new PalettizedFile(path, hasSections, installedManagers);
        boolean isLoaded = false;
        try {
            palettizedFile.load();
            isLoaded = true;
        } finally {
            if (!isLoaded) {
                palettizedFile.file.close();
            }
        }
        return palettizedFile;
    }

    /**
     * Replaces the file with its compacted copy when a power loss undid the rename in {@link #replaceFile}. The file
     * can then lack the last saves, because a closing compaction forces only the copy to disk.
     */
    private static void recoverCompactedFile(Path path, boolean hasSections, Set<String> installedManagers)
        throws IOException {
        Path compacted = getCompactedPath(path);
        if (!Files.exists(compacted) || !Files.exists(path)) {
            return;
        }
        boolean isUsable;
        try {
            isUsable = isNewerAndWhole(compacted, path, hasSections, installedManagers);
        } catch (IOException exception) {
            Palettized.LOG.warn("file.compacted.unreadable file={}", path, exception);
            return;
        }
        if (isUsable) {
            Files.move(compacted, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            Palettized.LOG.info("file.compacted.recovered file={}", path);
        }
    }

    private static Path getCompactedPath(Path path) {
        return path.resolveSibling(path.getFileName() + ".tmp");
    }

    private static boolean isNewerAndWhole(Path compacted, Path path, boolean hasSections,
        Set<String> installedManagers) throws IOException {
        // when a copy can't replace the file, the file stays in use, and close() writes into the file after the copy
        boolean isOlder = Files.getLastModifiedTime(compacted)
            .compareTo(Files.getLastModifiedTime(path)) < 0;
        if (isOlder) {
            return false;
        }
        PalettizedFile copy = new PalettizedFile(compacted, hasSections, installedManagers);
        try (RandomAccessFile opened = copy.file) {
            return copy.isWhole();
        }
    }

    private boolean isWhole() throws IOException {
        end = file.length();
        if (!loadIndex()) {
            return false;
        }
        // a power loss during the sync can leave the end of the file on disk without the bytes before the end
        long trailerStart = end - PalettizedFileFormat.TRAILER_BYTES;
        long position = PalettizedFileFormat.HEADER_BYTES;
        while (position < trailerStart) {
            Batch batch = readBatch(position);
            if (batch == null) {
                return false;
            }
            position = batch.end();
        }
        return position == trailerStart;
    }

    private void load() throws IOException {
        end = file.length();
        // a crash can leave a new file without a whole header
        if (end < PalettizedFileFormat.HEADER_BYTES) {
            writeHeader();
            end = PalettizedFileFormat.HEADER_BYTES;
            return;
        }
        ByteBuffer header = readAt(0, PalettizedFileFormat.HEADER_BYTES);
        boolean validMagic = header.getInt() == PalettizedFileFormat.MAGIC;
        int version = header.getInt();
        if (validMagic && version != PalettizedBlockManager.SAVE_VERSION) {
            throw new IOException(
                "Palettized file " + path
                    + " of version "
                    + version
                    + " (expected "
                    + PalettizedBlockManager.SAVE_VERSION
                    + ")");
        }
        if (!validMagic || !loadIndex()) {
            scanBatches();
        }
        if (!validMagic) {
            if (index.isEmpty() && header.getLong(0) == 0) {
                // after a power loss, a new file can have its length and only zeros
                file.setLength(PalettizedFileFormat.HEADER_BYTES);
                end = PalettizedFileFormat.HEADER_BYTES;
                deadBytes = 0;
            } else if (index.isEmpty()) {
                throw new IOException(path + " has no batch of records (expected a Palettized file)");
            }
            writeHeader();
        }
        nameUnknownManagers();
        for (Map.Entry<Long, RecordLocation> record : index.entrySet()) {
            int size = record.getValue()
                .size();
            if (isInstalled(record.getKey())) {
                liveBytes += size;
            } else {
                uninstalledBytes += size;
            }
        }
        liveBytes += getSize(namesLocation);
        newRecordsStart = end;
        recordCount = index.size();
    }

    private void writeHeader() throws IOException {
        file.seek(0);
        file.write(PalettizedFileFormat.encodeHeader(PalettizedBlockManager.SAVE_VERSION));
    }

    private ByteBuffer readAt(long position, int length) throws IOException {
        byte[] bytes = new byte[length];
        file.seek(position);
        file.readFully(bytes);
        return ByteBuffer.wrap(bytes);
    }

    /** Returns false when the file doesn't end in a trailer that points at a whole index. */
    private boolean loadIndex() throws IOException {
        long trailerStart = end - PalettizedFileFormat.TRAILER_BYTES;
        if (trailerStart < PalettizedFileFormat.HEADER_BYTES) {
            return false;
        }
        ByteBuffer trailer = readAt(trailerStart, PalettizedFileFormat.TRAILER_BYTES);
        if (trailer.getInt() != PalettizedFileFormat.TRAILER_MARKER) {
            return false;
        }
        long indexStart = Integer.toUnsignedLong(trailer.getInt());
        Batch batch = readBatch(indexStart);
        if (batch == null || batch.end() != trailerStart) {
            return false;
        }
        SortedMap<Long, RecordLocation> loaded = new TreeMap<>();
        try {
            RecordLocation names = PalettizedFileFormat.decodeIndex(decompressIndex(batch), loaded);
            managerNames = names != null ? PalettizedFileFormat.decodeNames(readPayload(names)) : new ArrayList<>();
            namesLocation = names;
        } catch (IOException | BufferUnderflowException exception) {
            Palettized.LOG.warn("file.index.damaged file={}", path, exception);
            return false;
        }
        index = loaded;
        deadBytes = trailer.getLong();
        closingBytes = end - indexStart;
        return true;
    }

    private static byte[] decompressIndex(Batch batch) throws IOException {
        ByteBuffer records = ByteBuffer.wrap(batch.records);
        RecordHeader header = RecordHeader.read(records);
        byte[] frame = new byte[header.storedLength()];
        records.get(frame);
        return StoredRecord.decompressUnchecked(frame, header.rawLength());
    }

    private GroupPayload readGroup(RecordGroup group) throws IOException {
        GroupPayload payload = LOADED_GROUPS.getIfPresent(group);
        if (payload == null) {
            payload = StoredRecord.parseGroup(readAt(group.start(), group.size()).array());
            LOADED_GROUPS.put(group, payload);
        }
        return payload;
    }

    private byte[] readPayload(RecordLocation location) throws IOException {
        ByteBuffer record = readAt(location.start(), location.size());
        int rawLength = record.getInt(PalettizedFileFormat.RAW_LENGTH_OFFSET);
        byte[] frame = Arrays.copyOfRange(record.array(), PalettizedFileFormat.RECORD_HEADER_BYTES, location.size());
        return StoredRecord.decompress(frame, rawLength, location.hash());
    }

    /** Builds the index from the batches. A batch that isn't whole, or doesn't match its hash, is skipped. */
    private void scanBatches() throws IOException {
        index = new TreeMap<>();
        managerNames = new ArrayList<>();
        namesLocation = null;
        deadBytes = 0;
        closingBytes = 0;
        needsIndex = true;
        hasNewRecords = true;
        long skippedBytes = 0;
        boolean isDamaged = false;
        long position = PalettizedFileFormat.HEADER_BYTES;
        while (position < end) {
            Batch batch = readBatch(position);
            if (batch != null) {
                applyBatch(batch);
                position = batch.end();
            } else {
                long next = findMarker(position + 1);
                skippedBytes += next - position;
                isDamaged |= next < end && !isTrailer(position, next);
                position = next;
            }
        }
        deadBytes += skippedBytes;
        Palettized.LOG.info("file.scanned file={} records={} skippedBytes={}", path, index.size(), skippedBytes);
        if (isDamaged) {
            keepDamagedCopy();
        }
    }

    // a write after a clean close leaves the old trailer between two batches
    private boolean isTrailer(long start, long next) throws IOException {
        return next - start == PalettizedFileFormat.TRAILER_BYTES
            && readAt(start, Integer.BYTES).getInt() == PalettizedFileFormat.TRAILER_MARKER;
    }

    /**
     * Copies the file with its damaged bytes, because a later write or compaction drops them. An earlier copy stays.
     */
    synchronized void keepDamagedCopy() {
        Path copy = path.resolveSibling(path.getFileName() + ".damaged");
        Palettized.LOG.error("file.damaged file={} copy={}", path, copy);
        if (Files.exists(copy)) {
            return;
        }
        try {
            Files.copy(path, copy);
        } catch (IOException exception) {
            Palettized.LOG.error("file.damaged.copy.failed file={}", path, exception);
        }
    }

    /** Returns null when the file doesn't have a whole batch at {@code start} that matches its hash. */
    @Nullable
    private Batch readBatch(long start) throws IOException {
        long recordsStart = start + PalettizedFileFormat.BATCH_HEADER_BYTES;
        if (start < PalettizedFileFormat.HEADER_BYTES || recordsStart > end) {
            return null;
        }
        ByteBuffer header = readAt(start, PalettizedFileFormat.BATCH_HEADER_BYTES);
        int marker = header.getInt();
        int length = header.getInt();
        long hash = header.getLong();
        if (marker != PalettizedFileFormat.BATCH_MARKER || length < 0 || recordsStart + length > end) {
            return null;
        }
        byte[] records = readAt(recordsStart, length).array();
        return PalettizedFileFormat.hashBatch(records) == hash ? new Batch(start, records) : null;
    }

    private long findMarker(long from) throws IOException {
        final int WINDOW_BYTES = 1 << 16;
        for (long start = from; start + Integer.BYTES <= end; start += WINDOW_BYTES - Integer.BYTES + 1) {
            ByteBuffer window = readAt(start, (int) Math.min(WINDOW_BYTES, end - start));
            for (int i = 0; i + Integer.BYTES <= window.limit(); i++) {
                if (window.getInt(i) == PalettizedFileFormat.BATCH_MARKER) {
                    return start + i;
                }
            }
        }
        return end;
    }

    private void applyBatch(Batch batch) throws IOException {
        ByteBuffer records = ByteBuffer.wrap(batch.records);
        while (records.hasRemaining()) {
            long start = batch.start + PalettizedFileFormat.BATCH_HEADER_BYTES + records.position();
            RecordHeader header = RecordHeader.read(records);
            byte[] frame = new byte[header.storedLength()];
            records.get(frame);
            int size = PalettizedFileFormat.RECORD_HEADER_BYTES + header.storedLength();
            if (header.type() == RecordType.GROUP) {
                applyGroup(start, size, new GroupPayload(frame, header.rawLength()));
                continue;
            }
            long orderKey = PalettizedFileFormat.toOrderKey(header.type(), header.key());
            if (header.type() == RecordType.INDEX) {
                deadBytes += size;
                continue;
            }
            if (header.rawLength() == 0) {
                deadBytes += size + getSize(index.remove(orderKey));
                continue;
            }

            RecordLocation location = new RecordLocation(start, size, hashStoredPayload(frame, header.rawLength()));
            if (header.type() == RecordType.MANAGER_NAMES) {
                deadBytes += namesLocation != null ? namesLocation.size() : 0;
                namesLocation = location;
                managerNames = PalettizedFileFormat
                    .decodeNames(StoredRecord.decompressUnchecked(frame, header.rawLength()));
            } else {
                deadBytes += getSize(index.put(orderKey, location));
            }
        }
    }

    private void applyGroup(long start, int size, GroupPayload payload) {
        try {
            Map<Long, GroupPayload.Slice> members = payload.getMembers();
            RecordGroup group = new RecordGroup(start, size, members.size());
            for (Map.Entry<Long, GroupPayload.Slice> member : members.entrySet()) {
                HashCode hash = PalettizedFileFormat.hashPayload(payload.get(member.getKey()));
                RecordLocation location = RecordLocation.createMember(
                    group,
                    member.getValue()
                        .length(),
                    payload.getRawLength(),
                    hash);
                deadBytes += getSize(index.put(member.getKey(), location));
            }
        } catch (DamagedRecordException exception) {
            Palettized.LOG.error("file.group.damaged file={} start={}", path, start, exception);
            deadBytes += size;
            keepDamagedCopy();
        }
    }

    private static HashCode hashStoredPayload(byte[] frame, int rawLength) {
        try {
            return PalettizedFileFormat.hashPayload(StoredRecord.decompressUnchecked(frame, rawLength));
        } catch (DamagedRecordException exception) {
            return PalettizedFileFormat.hashPayload(frame);
        }
    }

    // a record has its manager as a position in the list of names. A scan can skip the batch that has the newest
    // list, so a record can have a position past the end of the list. Such a manager gets an empty name. Its records
    // are dead, and a new manager doesn't get its position
    private void nameUnknownManagers() {
        for (long orderKey : index.keySet()) {
            if (PalettizedFileFormat.getTypeCode(orderKey) == RecordType.MANAGER_DATA.getCode()) {
                while (managerNames.size() <= PalettizedFileFormat.getManager(orderKey)) {
                    managerNames.add("");
                }
            }
        }
    }

    private static int getSize(@Nullable RecordLocation location) {
        return location != null ? location.size() : 0;
    }

    private boolean isInstalled(long orderKey) {
        return PalettizedFileFormat.getTypeCode(orderKey) != RecordType.MANAGER_DATA.getCode()
            || installedManagers.contains(managerNames.get(PalettizedFileFormat.getManager(orderKey)));
    }

    /** Returns whether the file has the {@link RecordType#COLUMN} record of the column at {@code x, z} in the file. */
    public synchronized boolean hasColumn(int x, int z) {
        return index.containsKey(
            PalettizedFileFormat.packOrderKey(PalettizedFileFormat.packColumn(x, z), RecordType.COLUMN, 0, 0));
    }

    /**
     * Returns the records of the column at {@code x, z} in the file, without those of uninstalled managers. A
     * {@link LocalColumn} is split into one record for each section that has tags.
     *
     * @throws IOException if the file can't be read, or the {@link LocalColumn} of a section is damaged
     */
    public synchronized List<StoredRecord> read(int x, int z) throws IOException {
        List<StoredRecord> records = new ArrayList<>(readByOrderKey(selectInstalled(x, z, orderKey -> true)).values());
        for (Map.Entry<Integer, byte[]> section : readLocalColumn(PalettizedFileFormat.packColumn(x, z)).entrySet()) {
            records.add(createTagsRecord(section.getKey(), section.getValue()));
        }
        return records;
    }

    /** Returns the tags of each section in the column's {@link LocalColumn} by its y. Don't change the map. */
    private SortedMap<Integer, byte[]> readLocalColumn(int column) throws IOException {
        RecordLocation location = index.get(PalettizedFileFormat.packLocalColumnKey(column));
        if (location == null) {
            return Collections.emptySortedMap();
        }
        SortedMap<Integer, byte[]> tags = localColumns.getIfPresent(column);
        if (tags == null) {
            byte[] payload = location.group() == null ? readPayload(location)
                : StoredRecord.checkHash(
                    readGroup(location.group()).get(PalettizedFileFormat.packLocalColumnKey(column)),
                    location.hash());
            tags = LocalColumn.decode(payload);
            localColumns.put(column, tags);
        }
        return tags;
    }

    private static StoredRecord createTagsRecord(int sectionY, byte[] tags) {
        return new StoredRecord(RecordKey.createSectionTags(sectionY), () -> tags);
    }

    /**
     * Returns the records of each column with a {@link RecordType#COLUMN} record, as {@link #read} does.
     *
     * @param columns the x and the z in the file of each column
     * @return the records by the position in {@code columns}
     */
    public synchronized Map<ChunkCoordIntPair, List<StoredRecord>> readColumns(Collection<ChunkCoordIntPair> columns)
        throws IOException {
        List<Map.Entry<Long, RecordLocation>> records = new ArrayList<>();
        for (ChunkCoordIntPair column : columns) {
            if (hasColumn(column.chunkXPos, column.chunkZPos)) {
                records.addAll(selectInstalled(column.chunkXPos, column.chunkZPos, orderKey -> true));
            }
        }

        Map<ChunkCoordIntPair, List<StoredRecord>> columnRecords = new HashMap<>();
        for (Map.Entry<Long, StoredRecord> record : readByOrderKey(records).entrySet()) {
            int column = PalettizedFileFormat.getColumn(record.getKey());
            columnRecords.computeIfAbsent(
                new ChunkCoordIntPair(PalettizedFileFormat.getColumnX(column), PalettizedFileFormat.getColumnZ(column)),
                key -> new ArrayList<>())
                .add(record.getValue());
        }
        return columnRecords;
    }

    /**
     * Returns the records of each section that has a record, as {@link #read} does.
     *
     * @param sections the x and the z in the file and the y in the zone of each section
     * @return the records by the position in {@code sections}
     * @throws IOException if the file can't be read, or the {@link LocalColumn} of a section is damaged
     */
    public synchronized Map<ChunkPosition, List<StoredRecord>> readSections(Collection<ChunkPosition> sections)
        throws IOException {
        List<Map.Entry<Long, RecordLocation>> records = new ArrayList<>();
        for (ChunkPosition section : sections) {
            records.addAll(
                selectInstalled(
                    section.chunkPosX,
                    section.chunkPosZ,
                    orderKey -> PalettizedFileFormat.getSectionY(orderKey) == section.chunkPosY));
        }

        Map<ChunkPosition, List<StoredRecord>> sectionRecords = new HashMap<>();
        for (Map.Entry<Long, StoredRecord> record : readByOrderKey(records).entrySet()) {
            int column = PalettizedFileFormat.getColumn(record.getKey());
            ChunkPosition section = new ChunkPosition(
                PalettizedFileFormat.getColumnX(column),
                PalettizedFileFormat.getSectionY(record.getKey()),
                PalettizedFileFormat.getColumnZ(column));
            sectionRecords.computeIfAbsent(section, key -> new ArrayList<>())
                .add(record.getValue());
        }

        for (ChunkPosition section : sections) {
            int column = PalettizedFileFormat.packColumn(section.chunkPosX, section.chunkPosZ);
            byte[] tags = readLocalColumn(column).get(section.chunkPosY);
            if (tags != null) {
                sectionRecords.computeIfAbsent(section, key -> new ArrayList<>())
                    .add(createTagsRecord(section.chunkPosY, tags));
            }
        }
        return sectionRecords;
    }

    /**
     * Returns whether the section of the column at {@code x, z} in the file has a record that {@link #read} returns.
     */
    public synchronized boolean hasSection(int x, int z, int sectionY) throws IOException {
        return !selectInstalled(x, z, orderKey -> PalettizedFileFormat.getSectionY(orderKey) == sectionY).isEmpty()
            || readLocalColumn(PalettizedFileFormat.packColumn(x, z)).containsKey(sectionY);
    }

    /**
     * Returns the y of each section of the column at {@code x, z} in the file with a record that {@link #read} returns.
     */
    public synchronized SortedSet<Integer> listSections(int x, int z) throws IOException {
        SortedSet<Integer> sections = new TreeSet<>(readLocalColumn(PalettizedFileFormat.packColumn(x, z)).keySet());
        for (Map.Entry<Long, RecordLocation> record : selectInstalled(x, z, orderKey -> true)) {
            sections.add(PalettizedFileFormat.getSectionY(record.getKey()));
        }
        return sections;
    }

    /** Returns the selected records of the column without its {@link LocalColumn}. */
    private List<Map.Entry<Long, RecordLocation>> selectInstalled(int x, int z, LongPredicate selected) {
        List<Map.Entry<Long, RecordLocation>> records = new ArrayList<>();
        for (Map.Entry<Long, RecordLocation> record : PalettizedFileFormat
            .selectColumn(index, PalettizedFileFormat.packColumn(x, z))
            .entrySet()) {
            if (isInstalled(record.getKey()) && !isLocalColumn(record.getKey()) && selected.test(record.getKey())) {
                records.add(record);
            }
        }
        return records;
    }

    private static boolean isLocalColumn(long orderKey) {
        return PalettizedFileFormat.getTypeCode(orderKey) == RecordType.LOCAL_COLUMN.getCode();
    }

    /** Returns the records by order key. */
    private Map<Long, StoredRecord> readByOrderKey(List<Map.Entry<Long, RecordLocation>> records) throws IOException {
        Map<Long, StoredRecord> read = new LinkedHashMap<>();
        List<Map.Entry<Long, RecordLocation>> ungrouped = new ArrayList<>();
        // `LOADED_GROUPS` can evict a group between two records of the group. Keep the groups of this read
        Map<RecordGroup, GroupPayload> groups = new HashMap<>();
        for (Map.Entry<Long, RecordLocation> record : records) {
            RecordLocation location = record.getValue();
            if (location.group() == null) {
                ungrouped.add(record);
                continue;
            }
            long orderKey = record.getKey();
            GroupPayload loaded = groups.get(location.group());
            GroupPayload group = loaded != null ? loaded : readGroup(location.group());
            groups.put(location.group(), group);
            read.put(
                orderKey,
                new StoredRecord(
                    toRecordKey(orderKey),
                    () -> readOrMarkDamaged(
                        location,
                        () -> StoredRecord.checkHash(group.get(orderKey), location.hash()))));
        }
        readUngrouped(ungrouped, read);
        return read;
    }

    private void readUngrouped(List<Map.Entry<Long, RecordLocation>> records, Map<Long, StoredRecord> read)
        throws IOException {
        records.sort(
            Comparator.comparingLong(
                record -> record.getValue()
                    .start()));
        int first = 0;
        while (first < records.size()) {
            // records next to each other are one read
            int last = first;
            while (last + 1 < records.size() && records.get(last)
                .getValue()
                .end()
                == records.get(last + 1)
                    .getValue()
                    .start()) {
                last++;
            }
            long start = records.get(first)
                .getValue()
                .start();
            long runEnd = records.get(last)
                .getValue()
                .end();
            ByteBuffer run = readAt(start, Math.toIntExact(runEnd - start));
            for (Map.Entry<Long, RecordLocation> record : records.subList(first, last + 1)) {
                int rawLength = run.getInt(run.position() + PalettizedFileFormat.RAW_LENGTH_OFFSET);
                run.position(run.position() + PalettizedFileFormat.RECORD_HEADER_BYTES);
                byte[] frame = new byte[record.getValue()
                    .size() - PalettizedFileFormat.RECORD_HEADER_BYTES];
                run.get(frame);
                RecordLocation location = record.getValue();
                read.put(
                    record.getKey(),
                    new StoredRecord(
                        toRecordKey(record.getKey()),
                        () -> readOrMarkDamaged(
                            location,
                            () -> StoredRecord.decompress(frame, rawLength, location.hash()))));
            }
            first = last + 1;
        }
    }

    private byte[] readOrMarkDamaged(RecordLocation location, StoredRecord.Payload payload) throws IOException {
        try {
            return payload.decompress();
        } catch (DamagedRecordException exception) {
            damagedRecords.add(location);
            throw exception;
        }
    }

    private RecordKey toRecordKey(long orderKey) throws IOException {
        RecordType type = RecordType.findByCode(PalettizedFileFormat.getTypeCode(orderKey));
        String manager = type == RecordType.MANAGER_DATA ? managerNames.get(PalettizedFileFormat.getManager(orderKey))
            : null;
        int sectionY = hasSections ? PalettizedFileFormat.getSectionY(orderKey) : RecordKey.WHOLE_COLUMN;
        return new RecordKey(type, manager, sectionY);
    }

    /**
     * Appends one batch with the payloads that differ from the column's current records. A current record whose key
     * matches {@code replaced} and has no payload in {@code payloads} is deleted, except a record of an uninstalled
     * manager. When nothing changed, the file stays as it is.
     *
     * @throws IllegalArgumentException if a payload is of a section in a file of whole columns, or the reverse
     */
    public synchronized void write(int x, int z, Map<RecordKey, byte[]> payloads, Predicate<RecordKey> replaced)
        throws IOException {
        write(Collections.singletonList(new ColumnWrite(x, z, payloads, replaced)));
    }

    /**
     * Appends one batch with the records of several columns, each as {@link #write(int, int, Map, Predicate)} writes
     * one column.
     *
     * @param writes at most one write of each column
     */
    public synchronized void write(List<ColumnWrite> writes) throws IOException {
        Set<RecordKey> keys = new HashSet<>();
        for (ColumnWrite write : writes) {
            keys.addAll(
                write.payloads()
                    .keySet());
        }
        BatchWriter batch = new BatchWriter(end);
        List<String> names = addManagerNames(keys);
        if (names.size() > managerNames.size()) {
            batch.addNames(PalettizedFileFormat.encodeNames(names));
        }
        Map<Integer, SortedMap<Integer, byte[]>> writtenColumns = new HashMap<>();
        for (ColumnWrite write : writes) {
            addColumn(write, names, batch);
            addLocalColumn(write, batch, writtenColumns);
        }
        if (!batch.isEmpty()) {
            append(batch, names);
            localColumns.putAll(writtenColumns);
        }
    }

    private void addColumn(ColumnWrite write, List<String> names, BatchWriter batch) throws IOException {
        int column = PalettizedFileFormat.packColumn(write.x(), write.z());
        Map<RecordKey, byte[]> payloads = write.payloads();
        for (Map.Entry<RecordKey, byte[]> payload : payloads.entrySet()) {
            RecordKey key = payload.getKey();
            if (key.isWholeColumn() == hasSections) {
                String expected = hasSections ? "a section" : "a whole column";
                throw new IllegalArgumentException(key + " in " + path + " (expected a record of " + expected + ")");
            }
            if (key.type() == RecordType.LOCAL_COLUMN) {
                continue;
            }
            int manager = key.manager() != null ? names.indexOf(key.manager()) : 0;
            int sectionY = hasSections ? key.sectionY() : 0;
            long orderKey = PalettizedFileFormat.packOrderKey(column, key.type(), manager, sectionY);
            HashCode hash = PalettizedFileFormat.hashPayload(payload.getValue());
            RecordLocation current = index.get(orderKey);
            // a damaged record can have the hash of the same payload
            if (current == null || damagedRecords.contains(current)
                || !current.hash()
                    .equals(hash)) {
                batch.addPayload(orderKey, payload.getValue(), hash);
            }
        }
        for (long orderKey : PalettizedFileFormat.selectColumn(index, column)
            .keySet()) {
            if (isLocalColumn(orderKey)) {
                continue;
            }
            RecordKey key = toRecordKey(orderKey);
            if (isInstalled(orderKey) && write.replaced()
                .test(key) && !payloads.containsKey(key)) {
                batch.addDeletion(orderKey);
            }
        }
    }

    /**
     * Adds a {@link LocalColumn} with the tags of the write, and the current tags that the write doesn't replace.
     *
     * @param writtenColumns gets the tags by column when the batch has the record
     */
    private void addLocalColumn(ColumnWrite write, BatchWriter batch,
        Map<Integer, SortedMap<Integer, byte[]>> writtenColumns) throws IOException {
        int column = PalettizedFileFormat.packColumn(write.x(), write.z());
        long orderKey = PalettizedFileFormat.packLocalColumnKey(column);
        RecordLocation current = index.get(orderKey);
        SortedMap<Integer, byte[]> tags = new TreeMap<>();
        boolean isDamaged = false;
        if (current != null) {
            try {
                tags.putAll(readLocalColumn(column));
            } catch (DamagedRecordException exception) {
                // after a failed read, the tags can still be in the file. Only damaged tags are replaced
                isDamaged = true;
                Palettized.LOG.error("file.tags.lost file={} x={} z={}", path, write.x(), write.z(), exception);
                keepDamagedCopy();
            }
            tags.keySet()
                .removeIf(
                    y -> write.replaced()
                        .test(RecordKey.createSectionTags(y)));
        }
        for (Map.Entry<RecordKey, byte[]> payload : write.payloads()
            .entrySet()) {
            if (payload.getKey()
                .type() == RecordType.LOCAL_COLUMN) {
                tags.put(
                    payload.getKey()
                        .sectionY(),
                    payload.getValue());
            }
        }

        if (tags.isEmpty()) {
            if (current != null) {
                batch.addDeletion(orderKey);
            }
            return;
        }
        byte[] payload = LocalColumn.encode(tags);
        HashCode hash = PalettizedFileFormat.hashPayload(payload);
        // a damaged record can have the hash of the same tags
        if (current == null || isDamaged
            || !current.hash()
                .equals(hash)) {
            batch.addPayload(orderKey, payload, hash);
            writtenColumns.put(column, tags);
        }
    }

    private List<String> addManagerNames(Set<RecordKey> keys) throws IOException {
        List<String> names = new ArrayList<>(managerNames);
        for (RecordKey key : keys) {
            if (key.manager() != null && !names.contains(key.manager())) {
                names.add(key.manager());
            }
        }
        if (names.size() > PalettizedFileFormat.MAX_MANAGERS) {
            throw new IOException(
                names.size() + " manager names (expected up to " + PalettizedFileFormat.MAX_MANAGERS + ")");
        }
        return names;
    }

    private void append(BatchWriter batch, List<String> names) throws IOException {
        byte[] bytes = batch.toBytes();
        if (end + bytes.length > PalettizedFileFormat.MAX_FILE_BYTES) {
            throw new IOException("Palettized file " + path + " of " + end + " bytes is full (expected up to 4 GiB)");
        }
        file.seek(end);
        file.write(bytes);
        end += bytes.length;
        needsIndex = true;
        needsFlush = true;
        hasNewRecords = true;
        deadBytes += closingBytes;
        closingBytes = 0;
        if (batch.getNames() != null) {
            replaceLive(
                namesLocation,
                batch.getNames()
                    .size());
            namesLocation = batch.getNames();
            managerNames = names;
        }
        for (Map.Entry<Long, RecordLocation> record : batch.getWritten()
            .entrySet()) {
            RecordLocation previous = index.put(record.getKey(), record.getValue());
            replaceLive(
                previous,
                record.getValue()
                    .size());
        }
        for (Map.Entry<Long, RecordLocation> record : batch.getDeleted()
            .entrySet()) {
            replaceLive(index.remove(record.getKey()), 0);
            deadBytes += record.getValue()
                .size();
        }
        recordCount = index.size();
    }

    private void replaceLive(@Nullable RecordLocation previous, int size) {
        liveBytes += size - getSize(previous);
        deadBytes += getSize(previous);
    }

    /** Forces the batches written so far to disk. Reads and writes don't wait for the disk. */
    public void flush() throws IOException {
        // a flush on another thread clears `needsFlush` before the batches are on disk. Wait for that flush
        synchronized (flushLock) {
            flushBatches();
        }
    }

    private void flushBatches() throws IOException {
        FileDescriptor descriptor;
        synchronized (this) {
            if (closed || !needsFlush) {
                return;
            }
            needsFlush = false;
            descriptor = file.getFD();
        }
        try {
            descriptor.sync();
        } catch (SyncFailedException exception) {
            synchronized (this) {
                // the file can close during the sync. close() syncs the file too
                if (!closed) {
                    needsFlush = true;
                    throw exception;
                }
            }
        }
    }

    public synchronized boolean needsCompaction() {
        return deadBytes + uninstalledBytes > 0 || hasNewRecords;
    }

    /**
     * Returns whether the file has more dead bytes than live bytes, and more than
     * {@link WorldFormatConfig#getMinDeadBytes}.
     */
    public synchronized boolean isDueForCompaction() {
        return deadBytes + uninstalledBytes > Math.max(liveBytes, WorldFormatConfig.getMinDeadBytes());
    }

    public boolean isClosed() {
        return closed;
    }

    /** Returns the approximate heap size of the index. */
    public long getIndexBytes() {
        // the heap size of one entry of `index`, measured on a converted world
        final int RECORD_BYTES = 145;
        return (long) recordCount * RECORD_BYTES;
    }

    /** Returns whether {@link #close} would write to the file. */
    public boolean isChanged() {
        return needsIndex;
    }

    public synchronized void closeIfUnchanged() throws IOException {
        if (!needsIndex) {
            close();
        }
    }

    /**
     * Copies the live records into a new file as {@link GroupedCopy} does, and replaces this file with the new file.
     * Batches that other threads append during the copy are copied too. When the file can't be replaced, such as while
     * another program has the file open, this file stays in use.
     *
     * @param isInUse whether the file stays in use. The records written since the last compaction then stay out of the
     *                groups, and {@link #close} writes the index
     */
    public void compact(boolean isInUse) throws IOException {
        Snapshot snapshot;
        synchronized (this) {
            if (closed || !needsCompaction()) {
                return;
            }
            snapshot = takeSnapshot();
        }
        Path compacted = getCompactedPath(path);
        try {
            CompactedFile copy = copyLiveRecords(snapshot, compacted, isInUse);
            // flush() clears `needsFlush` before the sync ends. Wait for a flush on another thread before the swap
            synchronized (flushLock) {
                replaceWithCopy(snapshot, copy, isInUse);
            }
        } finally {
            Files.deleteIfExists(compacted);
        }
    }

    private Snapshot takeSnapshot() {
        deadBytes += closingBytes;
        closingBytes = 0;
        needsIndex = true;
        SortedMap<Long, RecordLocation> live = new TreeMap<>(index);
        live.keySet()
            .removeIf(orderKey -> !isInstalled(orderKey));
        return new Snapshot(live, managerNames, end, deadBytes, newRecordsStart);
    }

    private CompactedFile copyLiveRecords(Snapshot snapshot, Path compacted, boolean isInUse) throws IOException {
        Map<Long, RecordLocation> moved;
        RecordLocation names = null;
        long position = PalettizedFileFormat.HEADER_BYTES;
        try (RandomAccessFile source = new RandomAccessFile(path.toFile(), "r");
            FileOutputStream target = new FileOutputStream(compacted.toFile())) {
            OutputStream buffered = new BufferedOutputStream(target);
            buffered.write(PalettizedFileFormat.encodeHeader(PalettizedBlockManager.SAVE_VERSION));
            if (!snapshot.managerNames()
                .isEmpty()) {
                BatchWriter batch = new BatchWriter(position);
                batch.addNames(PalettizedFileFormat.encodeNames(snapshot.managerNames()));
                names = batch.getNames();
                position += writeBatch(batch, buffered);
            }
            GroupedCopy copy = new GroupedCopy(
                source,
                buffered,
                position,
                isInUse ? snapshot.newRecordsStart() : Long.MAX_VALUE);
            position = copy.copy(snapshot.live());
            moved = copy.getCopied();
            if (copy.hasDamagedRecord()) {
                keepDamagedCopy();
            }
            buffered.flush();
            // appendTail() adds the index of a closing compaction, and forces the copy to disk
            if (isInUse) {
                target.getFD()
                    .sync();
            }
        }
        return new CompactedFile(compacted, moved, names, position);
    }

    private static int writeBatch(BatchWriter batch, OutputStream target) throws IOException {
        byte[] bytes = batch.toBytes();
        target.write(bytes);
        return bytes.length;
    }

    private synchronized void replaceWithCopy(Snapshot snapshot, CompactedFile copy, boolean isInUse)
        throws IOException {
        if (closed) {
            return;
        }
        FileState moved = moveRecords(snapshot, copy);
        byte[] indexAndTrailer = isInUse ? new byte[0] : createClosingBytes(moved);
        appendTail(snapshot.end(), indexAndTrailer, copy.path());
        if (needsFlush && isInUse) {
            // a power loss can undo the rename, and open() recovers only a copy with an index. Force the old file to
            // disk first
            file.getFD()
                .sync();
            needsFlush = false;
        }
        replaceFile(copy.path());
        needsFlush = false;
        useCompactedFile(moved, indexAndTrailer.length);
        hasNewRecords = isInUse || moved.end() > copy.end();
        newRecordsStart = copy.end();
    }

    /**
     * Appends the batches from {@code tailStart} and then {@code indexAndTrailer}, and forces the compacted file to
     * disk. When both are empty, the compacted file stays as it is.
     */
    private void appendTail(long tailStart, byte[] indexAndTrailer, Path compacted) throws IOException {
        final int BUFFER_BYTES = 1 << 16;
        if (end == tailStart && indexAndTrailer.length == 0) {
            return;
        }
        try (FileOutputStream target = new FileOutputStream(compacted.toFile(), true)) {
            byte[] buffer = new byte[BUFFER_BYTES];
            file.seek(tailStart);
            long remaining = end - tailStart;
            while (remaining > 0) {
                int length = (int) Math.min(buffer.length, remaining);
                file.readFully(buffer, 0, length);
                target.write(buffer, 0, length);
                remaining -= length;
            }
            target.write(indexAndTrailer);
            target.getFD()
                .sync();
        }
    }

    private void replaceFile(Path compacted) throws IOException {
        // Windows doesn't replace a file that is open
        file.close();
        try {
            Files.move(compacted, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            reopen();
        }
    }

    private void reopen() throws IOException {
        try {
            file = new RandomAccessFile(path.toFile(), "rw");
        } catch (IOException exception) {
            // the records are on disk. `open()` on the path finds them
            closed = true;
            throw exception;
        }
    }

    private FileState moveRecords(Snapshot snapshot, CompactedFile copy) {
        long tailDistance = copy.end() - snapshot.end();
        SortedMap<Long, RecordLocation> moved = new TreeMap<>();
        for (Map.Entry<Long, RecordLocation> record : index.entrySet()) {
            RecordLocation location = record.getValue();
            RecordLocation movedLocation = location.start() >= snapshot.end() ? location.moveBy(tailDistance)
                : copy.records()
                    .get(record.getKey());
            // the copy doesn't have the records of uninstalled managers
            if (movedLocation != null) {
                moved.put(record.getKey(), movedLocation);
            }
        }
        RecordLocation names = namesLocation;
        if (names != null) {
            names = names.start() >= snapshot.end() ? names.moveBy(tailDistance) : copy.names();
        }
        return new FileState(moved, names, end + tailDistance, deadBytes - snapshot.deadBytes());
    }

    private void useCompactedFile(FileState moved, int closingLength) {
        index = moved.index();
        namesLocation = moved.names();
        liveBytes = getSize(namesLocation);
        for (RecordLocation location : index.values()) {
            liveBytes += location.size();
        }
        end = moved.end() + closingLength;
        deadBytes = moved.deadBytes();
        uninstalledBytes = 0;
        closingBytes = closingLength;
        needsIndex = closingLength == 0;
        recordCount = index.size();
    }

    /** Appends the index and a trailer when the file changed, and forces the file to disk. */
    @Override
    public synchronized void close() throws IOException {
        if (closed) {
            return;
        }
        try (RandomAccessFile closing = file) {
            if (needsIndex) {
                // a failed write can leave bytes past the end
                closing.setLength(end);
                closing.seek(end);
                closing.write(createClosingBytes(new FileState(index, namesLocation, end, deadBytes)));
                closing.getFD()
                    .sync();
            }
        } finally {
            closed = true;
        }
    }

    private static byte[] createClosingBytes(FileState state) {
        BatchWriter batch = new BatchWriter(state.end());
        batch.addIndex(PalettizedFileFormat.encodeIndex(state.index(), state.names()));
        byte[] indexBytes = batch.toBytes();
        return ByteBuffer.allocate(indexBytes.length + PalettizedFileFormat.TRAILER_BYTES)
            .put(indexBytes)
            .putInt(PalettizedFileFormat.TRAILER_MARKER)
            .putInt((int) state.end())
            .putLong(state.deadBytes())
            .array();
    }

    /** Returns the {@code x << 5 | z} of each column with a {@link RecordType#COLUMN} record. */
    public synchronized List<Integer> listColumns() {
        List<Integer> columns = new ArrayList<>();
        for (int x = 0; x < PalettizedFileFormat.COLUMNS_PER_SIDE; x++) {
            for (int z = 0; z < PalettizedFileFormat.COLUMNS_PER_SIDE; z++) {
                if (hasColumn(x, z)) {
                    columns.add(PalettizedFileFormat.packColumn(x, z));
                }
            }
        }
        return Collections.unmodifiableList(columns);
    }

    private static final class Batch {

        final long start;
        final byte[] records;

        Batch(long start, byte[] records) {
            this.start = start;
            this.records = records;
        }

        long end() {
            return start + PalettizedFileFormat.BATCH_HEADER_BYTES + records.length;
        }
    }

    @Desugar
    private record RecordHeader(RecordType type, int key, int storedLength, int rawLength) {

        static RecordHeader read(ByteBuffer bytes) throws IOException {
            return new RecordHeader(RecordType.findByCode(bytes.get()), bytes.getInt(), bytes.getInt(), bytes.getInt());
        }
    }

    /** The records to copy into a compacted file, and the state of this file at that moment. */
    @Desugar
    private record Snapshot(SortedMap<Long, RecordLocation> live, List<String> managerNames, long end, long deadBytes,
        long newRecordsStart) {}

    /** The compacted file at {@code path}, and where the records of a {@link Snapshot} are in it. */
    @Desugar
    private record CompactedFile(Path path, Map<Long, RecordLocation> records, @Nullable RecordLocation names,
        long end) {}

    /** Where the records of a file are. The index and the trailer at the end of the file don't count. */
    @Desugar
    private record FileState(SortedMap<Long, RecordLocation> index, @Nullable RecordLocation names, long end,
        long deadBytes) {}
}
