package com.armisael.palettized.worldformat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;

import com.armisael.palettized.Palettized;
import com.github.bsideup.jabel.Desugar;

/**
 * The region files and zone files of one dimension. A region file {@code r.<x>.<z>.palettized} has the records of whole
 * columns, and a zone file {@code z.<x>.<y>.<z>.palettized} has the records of sections. The sections of a chunk are in
 * the zone at height 0, and a zone at another height has the sections of a taller world. A chunk is saved when its
 * region file has the {@link RecordKey#COLUMN} record. A file is opened on its first use. {@link #finishSave} closes a
 * file that isn't used for {@link #MAX_IDLE_SAVES} saves, {@link #limitOpenFiles} closes unchanged files, and
 * {@link #close} closes every file.
 *
 * <p>
 * Any thread may call these methods. Chunk coordinates are those of the world.
 */
public final class PalettizedFolder {

    private static final int MAX_IDLE_SAVES = 2;
    private static final int IN_FILE_MASK = PalettizedFileFormat.COLUMNS_PER_SIDE - 1;

    // the folders of all dimensions share one limit
    private static final Set<OpenFile> OPEN_FILES = ConcurrentHashMap.newKeySet();
    private static final AtomicLong USES = new AtomicLong();
    private static final Lock LIMIT_LOCK = new ReentrantLock();

    private final Path folder;
    private final Set<String> installedManagers;
    private final Map<FilePosition, OpenFile> files = new HashMap<>();
    // a lookup in a file that doesn't exist would ask the file system each time
    private final Set<FilePosition> missingFiles = ConcurrentHashMap.newKeySet();
    private int saves;

    /**
     * @param folder            the {@code region} folder of the dimension. The first write creates the folder
     * @param installedManagers the names of the installed ChunkAPI managers
     */
    public PalettizedFolder(Path folder, Set<String> installedManagers) {
        this.folder = folder;
        this.installedManagers = installedManagers;
    }

    /** Returns whether a chunk is saved at the position. */
    public boolean hasChunk(int chunkX, int chunkZ) throws IOException {
        return runOnFile(
            FilePosition.ofRegion(chunkX, chunkZ),
            false,
            false,
            region -> region.hasColumn(chunkX & IN_FILE_MASK, chunkZ & IN_FILE_MASK));
    }

    /**
     * Returns the records of the chunk's column and of its sections in the zone at height 0, or an empty list when no
     * chunk is saved at the position.
     */
    public List<StoredRecord> read(int chunkX, int chunkZ) throws IOException {
        // the lock of the region file keeps a write of the chunk from running between the two reads
        return runOnFile(FilePosition.ofRegion(chunkX, chunkZ), false, Collections.emptyList(), region -> {
            int x = chunkX & IN_FILE_MASK;
            int z = chunkZ & IN_FILE_MASK;
            if (!region.hasColumn(x, z)) {
                return Collections.emptyList();
            }
            List<StoredRecord> records = new ArrayList<>(region.read(x, z));
            records.addAll(
                runOnFile(
                    FilePosition.ofZone(chunkX, 0, chunkZ),
                    false,
                    Collections.emptyList(),
                    zone -> zone.read(x, z)));
            return records;
        });
    }

    /** Returns the records of the whole column, or an empty list when no chunk is saved at the position. */
    public List<StoredRecord> readColumn(int chunkX, int chunkZ) throws IOException {
        ChunkCoordIntPair column = new ChunkCoordIntPair(chunkX, chunkZ);
        return readColumns(Collections.singletonList(column)).getOrDefault(column, Collections.emptyList());
    }

    /**
     * Returns the records of each column as {@link #readColumn} does, by the chunk's position. A position without a
     * saved chunk has no entry. The columns of one region file are read together.
     */
    public Map<ChunkCoordIntPair, List<StoredRecord>> readColumns(Collection<ChunkCoordIntPair> columns)
        throws IOException {
        return readByFile(
            columns,
            column -> FilePosition.ofRegion(column.chunkXPos, column.chunkZPos),
            column -> new ChunkCoordIntPair(column.chunkXPos & IN_FILE_MASK, column.chunkZPos & IN_FILE_MASK),
            PalettizedFile::readColumns);
    }

    /**
     * Returns the records of one section. The {@code sectionY} of each key is {@link #getSectionInZone}.
     *
     * @param sectionY the section's y in the world. A world of vanilla's height has the sections 0 to 15
     */
    public List<StoredRecord> readSection(int sectionX, int sectionY, int sectionZ) throws IOException {
        ChunkPosition section = new ChunkPosition(sectionX, sectionY, sectionZ);
        return readSections(Collections.singletonList(section)).getOrDefault(section, Collections.emptyList());
    }

    /**
     * Returns the records of each section as {@link #readSection} does, by the section's position. A section without a
     * record has no entry. The sections of one zone file are read together.
     */
    public Map<ChunkPosition, List<StoredRecord>> readSections(Collection<ChunkPosition> sections) throws IOException {
        return readByFile(
            sections,
            section -> FilePosition.ofSection(section.chunkPosX, section.chunkPosY, section.chunkPosZ),
            section -> new ChunkPosition(
                section.chunkPosX & IN_FILE_MASK,
                getSectionInZone(section.chunkPosY),
                section.chunkPosZ & IN_FILE_MASK),
            PalettizedFile::readSections);
    }

    /**
     * Reads each file once, and returns the records by the position in {@code positions}.
     *
     * @param toInFile returns the position in its file of a position in the world
     * @param read     reads the records at positions in a file
     */
    private <P> Map<P, List<StoredRecord>> readByFile(Collection<P> positions, Function<P, FilePosition> findFile,
        UnaryOperator<P> toInFile, FileRead<P> read) throws IOException {
        Map<FilePosition, Map<P, P>> files = new LinkedHashMap<>();
        for (P position : positions) {
            files.computeIfAbsent(findFile.apply(position), file -> new HashMap<>())
                .put(toInFile.apply(position), position);
        }

        Map<P, List<StoredRecord>> records = new HashMap<>();
        for (Map.Entry<FilePosition, Map<P, P>> file : files.entrySet()) {
            Map<P, P> positionsByInFile = file.getValue();
            Map<P, List<StoredRecord>> fileRecords = runOnFile(
                file.getKey(),
                false,
                Collections.emptyMap(),
                opened -> read.run(opened, positionsByInFile.keySet()));
            for (Map.Entry<P, List<StoredRecord>> inFile : fileRecords.entrySet()) {
                records.put(positionsByInFile.get(inFile.getKey()), inFile.getValue());
            }
        }
        return records;
    }

    public boolean hasSection(int sectionX, int sectionY, int sectionZ) throws IOException {
        return runOnFile(
            FilePosition.ofSection(sectionX, sectionY, sectionZ),
            false,
            false,
            zone -> zone.hasSection(sectionX & IN_FILE_MASK, sectionZ & IN_FILE_MASK, getSectionInZone(sectionY)));
    }

    /**
     * Writes the records of a chunk as {@link PalettizedFile#write} does. The records of the sections go to the zone at
     * height 0, and then the records of the whole column go to the region file. A chunk whose save stops between the
     * two has its earlier column, or isn't saved. {@link #read} returns the records of one write.
     */
    public void write(int chunkX, int chunkZ, Map<RecordKey, byte[]> payloads, Predicate<RecordKey> replaced)
        throws IOException {
        int x = chunkX & IN_FILE_MASK;
        int z = chunkZ & IN_FILE_MASK;
        boolean hasSections = !payloads.keySet()
            .stream()
            .allMatch(RecordKey::isWholeColumn);
        runOnFile(FilePosition.ofRegion(chunkX, chunkZ), true, null, region -> {
            // a chunk without section records doesn't create the zone file
            runOnFile(FilePosition.ofZone(chunkX, 0, chunkZ), hasSections, null, zone -> {
                writeSections(zone, x, z, payloads, replaced);
                return null;
            });
            writeColumn(region, x, z, payloads, replaced);
            return null;
        });
    }

    /** Writes the records of a whole column to its region file as {@link PalettizedFile#write} does. */
    public void writeColumn(int chunkX, int chunkZ, Map<RecordKey, byte[]> payloads, Predicate<RecordKey> replaced)
        throws IOException {
        writeColumns(Collections.singletonMap(new ChunkCoordIntPair(chunkX, chunkZ), payloads), replaced);
    }

    /**
     * Writes each column as {@link #writeColumn} does. The columns of one region file are one batch.
     *
     * @param columns the payloads of each column by the chunk's position
     * @throws IOException if a file can't be written. The other files are written
     */
    public void writeColumns(Map<ChunkCoordIntPair, Map<RecordKey, byte[]>> columns, Predicate<RecordKey> replaced)
        throws IOException {
        Map<FilePosition, List<ColumnWrite>> regions = new LinkedHashMap<>();
        for (Map.Entry<ChunkCoordIntPair, Map<RecordKey, byte[]>> column : columns.entrySet()) {
            ChunkCoordIntPair position = column.getKey();
            regions
                .computeIfAbsent(
                    FilePosition.ofRegion(position.chunkXPos, position.chunkZPos),
                    region -> new ArrayList<>())
                .add(
                    new ColumnWrite(
                        position.chunkXPos & IN_FILE_MASK,
                        position.chunkZPos & IN_FILE_MASK,
                        column.getValue(),
                        replaced));
        }

        writeFiles(regions);
    }

    private void writeFiles(Map<FilePosition, List<ColumnWrite>> writes) throws IOException {
        IOException failure = null;
        for (Map.Entry<FilePosition, List<ColumnWrite>> write : writes.entrySet()) {
            try {
                runOnFile(write.getKey(), true, null, file -> {
                    file.write(write.getValue());
                    return null;
                });
            } catch (IOException exception) {
                if (failure == null) {
                    failure = exception;
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Writes the records of one section to its zone file as {@link PalettizedFile#write} does, and deletes the other
     * records of the section. The {@code sectionY} of each key is {@link #getSectionInZone}.
     *
     * @param sectionY the section's y in the world
     */
    public void writeSection(int sectionX, int sectionY, int sectionZ, Map<RecordKey, byte[]> payloads)
        throws IOException {
        writeSections(Collections.singletonMap(new ChunkPosition(sectionX, sectionY, sectionZ), payloads));
    }

    /**
     * Writes each section as {@link #writeSection} does. The sections of one zone file are one batch.
     *
     * @param sections the payloads of each section by its position, as in {@link #listSections}
     * @throws IOException if a file can't be written. The other files are written
     */
    public void writeSections(Map<ChunkPosition, Map<RecordKey, byte[]>> sections) throws IOException {
        Map<FilePosition, Map<Integer, ColumnSections>> zones = new LinkedHashMap<>();
        for (Map.Entry<ChunkPosition, Map<RecordKey, byte[]>> section : sections.entrySet()) {
            ChunkPosition position = section.getKey();
            int column = PalettizedFileFormat
                .packColumn(position.chunkPosX & IN_FILE_MASK, position.chunkPosZ & IN_FILE_MASK);
            ColumnSections columnSections = zones
                .computeIfAbsent(
                    FilePosition.ofSection(position.chunkPosX, position.chunkPosY, position.chunkPosZ),
                    zone -> new LinkedHashMap<>())
                .computeIfAbsent(column, key -> new ColumnSections());
            columnSections.payloads.putAll(section.getValue());
            columnSections.sectionsInZone.add(getSectionInZone(position.chunkPosY));
        }

        Map<FilePosition, List<ColumnWrite>> zoneWrites = new LinkedHashMap<>();
        for (Map.Entry<FilePosition, Map<Integer, ColumnSections>> zone : zones.entrySet()) {
            List<ColumnWrite> writes = new ArrayList<>();
            for (Map.Entry<Integer, ColumnSections> column : zone.getValue()
                .entrySet()) {
                ColumnSections columnSections = column.getValue();
                writes.add(
                    new ColumnWrite(
                        PalettizedFileFormat.getColumnX(column.getKey()),
                        PalettizedFileFormat.getColumnZ(column.getKey()),
                        columnSections.payloads,
                        key -> columnSections.sectionsInZone.contains(key.sectionY())));
            }
            zoneWrites.put(zone.getKey(), writes);
        }
        writeFiles(zoneWrites);
    }

    /** Returns the y in its zone of a section at {@code sectionY} in the world, from 0 to 31. */
    public static int getSectionInZone(int sectionY) {
        return sectionY & IN_FILE_MASK;
    }

    /** Writes the payloads and the deletions of whole-column records to a region file at {@code x, z} in the file. */
    public static void writeColumn(PalettizedFile region, int x, int z, Map<RecordKey, byte[]> payloads,
        Predicate<RecordKey> replaced) throws IOException {
        region.write(x, z, selectPayloads(payloads, true), key -> key.isWholeColumn() && replaced.test(key));
    }

    /** Writes the payloads and the deletions of section records to a zone file at {@code x, z} in the file. */
    public static void writeSections(PalettizedFile zone, int x, int z, Map<RecordKey, byte[]> payloads,
        Predicate<RecordKey> replaced) throws IOException {
        zone.write(x, z, selectPayloads(payloads, false), key -> !key.isWholeColumn() && replaced.test(key));
    }

    private static Map<RecordKey, byte[]> selectPayloads(Map<RecordKey, byte[]> payloads, boolean isWholeColumn) {
        Map<RecordKey, byte[]> selected = new LinkedHashMap<>();
        for (Map.Entry<RecordKey, byte[]> payload : payloads.entrySet()) {
            if (payload.getKey()
                .isWholeColumn() == isWholeColumn) {
                selected.put(payload.getKey(), payload.getValue());
            }
        }
        return selected;
    }

    private <T> T runOnFile(FilePosition position, boolean create, @Nullable T absent, FileAction<T> action)
        throws IOException {
        while (true) {
            PalettizedFile file = openFile(position, create);
            if (file == null) {
                return absent;
            }
            synchronized (file) {
                // another thread can close the file between the two locks
                if (!file.isClosed()) {
                    return action.run(file);
                }
            }
        }
    }

    @Nullable
    private PalettizedFile openFile(FilePosition position, boolean create) throws IOException {
        PalettizedFile file;
        synchronized (this) {
            OpenFile open = files.get(position);
            if (open != null) {
                if (!open.file.isClosed()) {
                    open.use(saves);
                    return open.file;
                }
                // a compaction that can't open the file again leaves the file closed
                removeFile(open);
            }
            Path path = folder.resolve(position.toFileName());
            if (create) {
                Files.createDirectories(folder);
                missingFiles.remove(position);
            } else if (missingFiles.contains(position)) {
                return null;
            } else if (!Files.exists(path)) {
                missingFiles.add(position);
                return null;
            }
            file = PalettizedFile.open(path, !position.isRegion(), installedManagers);
            OpenFile opened = new OpenFile(this, file);
            opened.use(saves);
            files.put(position, opened);
            OPEN_FILES.add(opened);
        }
        // closing a file waits for the lock of the file. Release the lock of the folder first
        limitOpenFiles();
        return file;
    }

    /**
     * Closes the unchanged files used longest ago when the open files of all folders need too much memory. Changed
     * files stay open, because closing a changed file writes the index and waits for the disk.
     */
    private static void limitOpenFiles() {
        final long MAX_BYTES = 1 << 25;
        // threads that read different files can close each other's files. Keep the files used last open
        final int MIN_UNCHANGED_FILES = 64;
        // this thread can hold the lock of a file that the other thread closes. Don't wait for the other thread
        if (!LIMIT_LOCK.tryLock()) {
            return;
        }
        try {
            long bytes = 0;
            SortedMap<Long, OpenFile> unchangedByLastUse = new TreeMap<>();
            for (OpenFile opened : OPEN_FILES) {
                bytes += opened.getBytes();
                if (!opened.file.isChanged()) {
                    unchangedByLastUse.put(opened.lastUse, opened);
                }
            }

            int closable = unchangedByLastUse.size() - MIN_UNCHANGED_FILES;
            for (OpenFile opened : unchangedByLastUse.values()) {
                if (bytes <= MAX_BYTES || closable <= 0) {
                    break;
                }
                closable--;
                // read() opens the zone file of a chunk during the read of the region file. Keep the region file open
                if (Thread.holdsLock(opened.file)) {
                    continue;
                }
                opened.folder.run(opened, "close", PalettizedFile::closeIfUnchanged);
                if (opened.file.isClosed()) {
                    opened.folder.removeFile(opened);
                    bytes -= opened.getBytes();
                }
            }
        } finally {
            LIMIT_LOCK.unlock();
        }
    }

    private void removeFile(OpenFile opened) {
        OPEN_FILES.remove(opened);
        synchronized (this) {
            files.values()
                .remove(opened);
        }
    }

    public void keepDamagedCopy(int sectionX, int sectionY, int sectionZ, RecordKey key) throws IOException {
        FilePosition position = key.isWholeColumn() ? FilePosition.ofRegion(sectionX, sectionZ)
            : FilePosition.ofSection(sectionX, sectionY, sectionZ);
        runOnFile(position, false, null, file -> {
            file.keepDamagedCopy();
            return null;
        });
    }

    /** Forces the changed files to disk. */
    public void flush() throws IOException {
        for (OpenFile opened : copyOpenFiles()) {
            opened.file.flush();
        }
    }

    /**
     * Forces the changed files to disk after a save of the world, compacts one file that is due, and compacts and
     * closes the files that are no longer in use. A file that fails is logged, and stays in use.
     */
    public void finishSave() {
        List<OpenFile> open = copyOpenFiles();
        for (OpenFile opened : open) {
            run(opened, "flush", PalettizedFile::flush);
        }
        // a file that couldn't be replaced waits until the other due files had their turn
        open.stream()
            .filter(opened -> opened.file.isDueForCompaction())
            .min(Comparator.comparingInt(opened -> opened.lastCompactedSave))
            .ifPresent(opened -> compact(opened, true));
        int finishedSaves;
        synchronized (this) {
            finishedSaves = ++saves;
        }
        for (OpenFile opened : open) {
            if (finishedSaves - opened.lastUsedSave > MAX_IDLE_SAVES) {
                compactAndClose(opened);
            }
        }
    }

    /** Compacts every open file that needs a compaction, and closes every open file. A later use opens a file again. */
    public void close() {
        // a new world can have the folder of a deleted world
        missingFiles.clear();
        // a chunk with a column but without its sections reads as air. Force the sections to disk first
        closeFiles(position -> !position.isRegion());
        closeFiles(FilePosition::isRegion);
    }

    private void closeFiles(Predicate<FilePosition> selected) {
        List<OpenFile> open = new ArrayList<>();
        synchronized (this) {
            for (Map.Entry<FilePosition, OpenFile> file : files.entrySet()) {
                if (selected.test(file.getKey())) {
                    open.add(file.getValue());
                }
            }
        }
        open.parallelStream()
            .forEach(this::compactAndClose);
    }

    private void compactAndClose(OpenFile opened) {
        if (opened.file.needsCompaction()) {
            compact(opened, false);
        }
        closeFile(opened);
    }

    public int countFilesToCompact() {
        int files = 0;
        for (OpenFile opened : copyOpenFiles()) {
            if (opened.file.needsCompaction()) {
                files++;
            }
        }
        return files;
    }

    // a chunk that has a column and doesn't have sections reads as air. Put the zone files first, because flush() and
    // finishSave() force the files to disk in this order
    private synchronized List<OpenFile> copyOpenFiles() {
        return files.entrySet()
            .stream()
            .sorted(
                Comparator.comparing(
                    file -> file.getKey()
                        .isRegion()))
            .map(Map.Entry::getValue)
            .collect(Collectors.toList());
    }

    private void compact(OpenFile opened, boolean isInUse) {
        synchronized (this) {
            opened.lastCompactedSave = saves;
        }
        run(opened, "compact", file -> file.compact(isInUse));
    }

    private void closeFile(OpenFile opened) {
        run(opened, "close", PalettizedFile::close);
        removeFile(opened);
    }

    private void run(OpenFile opened, String operation, FileOperation action) {
        try {
            action.run(opened.file);
        } catch (IOException exception) {
            Palettized.LOG.error("folder.{}.failed folder={}", operation, folder, exception);
        }
    }

    /** Returns the position of each saved chunk of the dimension. */
    public List<ChunkCoordIntPair> listChunks() throws IOException {
        List<ChunkCoordIntPair> chunks = new ArrayList<>();
        for (FilePosition position : listFiles()) {
            if (position.isRegion()) {
                chunks.addAll(listColumns(position));
            }
        }
        return chunks;
    }

    /** Returns the position of each section that has a record. */
    public List<ChunkPosition> listSections() throws IOException {
        List<ChunkPosition> sections = new ArrayList<>();
        for (FilePosition position : listFiles()) {
            if (!position.isRegion()) {
                sections.addAll(listSections(position));
            }
        }
        return sections;
    }

    private List<ChunkPosition> listSections(FilePosition position) throws IOException {
        int firstX = position.x() << PalettizedFileFormat.SIDE_BITS;
        int firstY = position.y() << PalettizedFileFormat.SIDE_BITS;
        int firstZ = position.z() << PalettizedFileFormat.SIDE_BITS;
        return runOnListedFile(position, Collections.emptyList(), zone -> {
            List<ChunkPosition> sections = new ArrayList<>();
            for (int x = 0; x < PalettizedFileFormat.COLUMNS_PER_SIDE; x++) {
                for (int z = 0; z < PalettizedFileFormat.COLUMNS_PER_SIDE; z++) {
                    for (int y : zone.listSections(x, z)) {
                        sections.add(new ChunkPosition(firstX + x, firstY + y, firstZ + z));
                    }
                }
            }
            return sections;
        });
    }

    /**
     * Copies the records of the given chunks from one file of the folder. A chunk without a record in the file is
     * skipped.
     *
     * @param target a file that doesn't exist or is empty
     * @return the number of chunks with a record in the file
     * @throws IOException if a file can't be read or written, or a record of a given chunk is damaged
     */
    public int copyChunks(FilePosition position, Collection<ChunkCoordIntPair> chunks, Path target) throws IOException {
        int copiedChunks = 0;
        try (PalettizedFile copy = PalettizedFile.open(target, !position.isRegion(), installedManagers)) {
            for (ChunkCoordIntPair chunk : chunks) {
                if (!position.isFileOf(chunk.chunkXPos, chunk.chunkZPos)) {
                    continue;
                }
                int x = chunk.chunkXPos & IN_FILE_MASK;
                int z = chunk.chunkZPos & IN_FILE_MASK;
                List<StoredRecord> records = runOnFile(
                    position,
                    false,
                    Collections.emptyList(),
                    file -> file.read(x, z));
                if (records.isEmpty()) {
                    continue;
                }
                Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
                for (StoredRecord record : records) {
                    payloads.put(record.key(), record.decompress());
                }
                copy.write(x, z, payloads, key -> true);
                copiedChunks++;
            }
            copy.compact(false);
        }
        return copiedChunks;
    }

    private List<FilePosition> listFiles() throws IOException {
        if (!Files.isDirectory(folder)) {
            return Collections.emptyList();
        }
        try (Stream<Path> paths = Files.list(folder)) {
            return paths.map(
                path -> FilePosition.parse(
                    path.getFileName()
                        .toString()))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        }
    }

    private List<ChunkCoordIntPair> listColumns(FilePosition position) throws IOException {
        int firstX = position.x() << PalettizedFileFormat.SIDE_BITS;
        int firstZ = position.z() << PalettizedFileFormat.SIDE_BITS;
        List<Integer> columns = runOnListedFile(position, Collections.emptyList(), PalettizedFile::listColumns);
        List<ChunkCoordIntPair> chunks = new ArrayList<>();
        for (int column : columns) {
            chunks.add(
                new ChunkCoordIntPair(
                    firstX + PalettizedFileFormat.getColumnX(column),
                    firstZ + PalettizedFileFormat.getColumnZ(column)));
        }
        return chunks;
    }

    /** Runs the action as {@link #runOnFile} does, and closes the file again when the call opened the file. */
    private <T> T runOnListedFile(FilePosition position, T absent, FileAction<T> action) throws IOException {
        OpenFile open = findOpenFile(position);
        try {
            return runOnFile(position, false, absent, action);
        } finally {
            OpenFile opened = findOpenFile(position);
            if (open == null && opened != null) {
                closeFile(opened);
            }
        }
    }

    @Nullable
    private synchronized OpenFile findOpenFile(FilePosition position) {
        return files.get(position);
    }

    private interface FileAction<T> {

        T run(PalettizedFile file) throws IOException;
    }

    private interface FileRead<P> {

        Map<P, List<StoredRecord>> run(PalettizedFile file, Collection<P> positions) throws IOException;
    }

    private interface FileOperation {

        void run(PalettizedFile file) throws IOException;
    }

    /** The payloads of the sections of one column to write to a zone file, and the y in the zone of each section. */
    private static final class ColumnSections {

        final Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
        final Set<Integer> sectionsInZone = new HashSet<>();
    }

    /** An open file with the number of finished saves at its last use and its last compaction. */
    private static final class OpenFile {

        final PalettizedFolder folder;
        final PalettizedFile file;
        volatile long lastUse;
        volatile int lastUsedSave;
        volatile int lastCompactedSave = -1;

        OpenFile(PalettizedFolder folder, PalettizedFile file) {
            this.folder = folder;
            this.file = file;
        }

        void use(int save) {
            lastUse = USES.incrementAndGet();
            lastUsedSave = save;
        }

        long getBytes() {
            // operating systems limit the open files of a process. Count a small file as more than its index
            final int MIN_BYTES = 1 << 16;
            return Math.max(MIN_BYTES, file.getIndexBytes());
        }
    }

    /**
     * The position of a region file, in regions of 32 by 32 chunks, or of a zone file, in zones of 32 chunks by 32
     * sections by 32 chunks. A region has a {@code y} of 0.
     */
    @Desugar
    public record FilePosition(boolean isRegion, int x, int y, int z) {

        private static final String EXTENSION = ".palettized";
        // matches:
        // `z.0.0.0.palettized`
        // `z.-3.0.12.palettized`
        // rejects:
        // `z.0.0.0.palettized.tmp`
        private static final Pattern ZONE_NAME = Pattern
            .compile("z\\.(-?\\d+)\\.(-?\\d+)\\.(-?\\d+)" + Pattern.quote(EXTENSION));
        // matches:
        // `r.0.0.palettized`
        // `r.-3.12.palettized`
        // rejects:
        // `r.0.0.mca`
        private static final Pattern REGION_NAME = Pattern
            .compile("r\\.(-?\\d+)\\.(-?\\d+)" + Pattern.quote(EXTENSION));

        /** Returns the region of a chunk. */
        public static FilePosition ofRegion(int chunkX, int chunkZ) {
            return new FilePosition(
                true,
                chunkX >> PalettizedFileFormat.SIDE_BITS,
                0,
                chunkZ >> PalettizedFileFormat.SIDE_BITS);
        }

        /** Returns the zone at {@code zoneY} of a chunk. */
        public static FilePosition ofZone(int chunkX, int zoneY, int chunkZ) {
            return new FilePosition(
                false,
                chunkX >> PalettizedFileFormat.SIDE_BITS,
                zoneY,
                chunkZ >> PalettizedFileFormat.SIDE_BITS);
        }

        /** Returns the zone of a section at {@code sectionY} in the world. */
        public static FilePosition ofSection(int sectionX, int sectionY, int sectionZ) {
            return ofZone(sectionX, sectionY >> PalettizedFileFormat.SIDE_BITS, sectionZ);
        }

        @Nullable
        public static FilePosition parse(String fileName) {
            Matcher zone = ZONE_NAME.matcher(fileName);
            if (zone.matches()) {
                return new FilePosition(
                    false,
                    Integer.parseInt(zone.group(1)),
                    Integer.parseInt(zone.group(2)),
                    Integer.parseInt(zone.group(3)));
            }
            Matcher region = REGION_NAME.matcher(fileName);
            return region.matches()
                ? new FilePosition(true, Integer.parseInt(region.group(1)), 0, Integer.parseInt(region.group(2)))
                : null;
        }

        boolean isFileOf(int chunkX, int chunkZ) {
            return chunkX >> PalettizedFileFormat.SIDE_BITS == x && chunkZ >> PalettizedFileFormat.SIDE_BITS == z;
        }

        public String toFileName() {
            return (isRegion ? "r." + x + "." + z : "z." + x + "." + y + "." + z) + EXTENSION;
        }
    }
}
