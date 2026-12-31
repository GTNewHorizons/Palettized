package com.armisael.palettized.world;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.storage.ThreadedFileIOBase;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.worldformat.DamagedRecordException;
import com.armisael.palettized.worldformat.PalettizedFolder;
import com.armisael.palettized.worldformat.PalettizedFolder.FilePosition;
import com.armisael.palettized.worldformat.RecordKey;
import com.armisael.palettized.worldformat.StoredRecord;
import com.falsepattern.chunk.api.DataRegistry;
import com.github.bsideup.jabel.Desugar;

/**
 * Reads and writes the chunks of one dimension in its Palettized files. A thread of its own compacts and closes the
 * files after a save.
 */
public final class ChunkStorage {

    static final String FOLDER = "region";

    // every loader of a dimension shares the dimension's open files, as with vanilla's `RegionFileCache`
    private static final Map<Path, ChunkStorage> STORAGES = new ConcurrentHashMap<>();
    private static final ExecutorService MAINTENANCE = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Palettized files");
        thread.setDaemon(true);
        return thread;
    });

    // the count over every dimension when a server stop begins, and 0 at other times
    private static volatile int filesToCompact;

    private final Path dimensionFolder;
    private final PalettizedFolder palettizedFolder;
    // true from the end of a world save until its last chunk is written
    private final AtomicBoolean saveEnded = new AtomicBoolean();
    // a mod that saves by column and section doesn't queue chunks for the file IO thread
    private volatile boolean hasSectionSaves;
    // the positions of chunks whose file couldn't be read. The game generates such a chunk again, and a save of the
    // generated chunk would replace the chunk in the file
    private final Set<Long> unreadChunks = ConcurrentHashMap.newKeySet();
    // the game doesn't save a chunk again until the chunk changes, so failed saves wait here for a retry
    private final Map<Long, NBTTagCompound> failedSaves = new ConcurrentHashMap<>();

    /** Use {@link #of} while a world is loaded. */
    ChunkStorage(Path dimensionFolder) {
        this.dimensionFolder = dimensionFolder;
        this.palettizedFolder = new PalettizedFolder(
            dimensionFolder.resolve(FOLDER),
            DataRegistry.getRegisteredManagers());
    }

    /** @param dimensionFolder the folder of the world, or of the dimension in the folder of the world */
    public static ChunkStorage of(File dimensionFolder) {
        // two paths of one folder would open a file twice, and each would miss the writes of the other
        Path path = dimensionFolder.toPath()
            .toAbsolutePath()
            .normalize();
        return STORAGES.computeIfAbsent(path, ChunkStorage::new);
    }

    /** Returns whether the chunk is saved. A chunk whose file can't be read counts as not saved, and is logged. */
    public boolean canLoadChunk(int chunkX, int chunkZ) {
        try {
            return hasChunk(chunkX, chunkZ);
        } catch (IOException exception) {
            unreadChunks.add(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ));
            Palettized.LOG
                .error("chunk.find.failed folder={} chunkX={} chunkZ={}", dimensionFolder, chunkX, chunkZ, exception);
            return false;
        }
    }

    public boolean hasChunk(int chunkX, int chunkZ) throws IOException {
        return failedSaves.containsKey(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ))
            || palettizedFolder.hasChunk(chunkX, chunkZ);
    }

    /**
     * Returns the NBT of the chunk as {@link #readChunk} does. When the file can't be read, {@link #writeChunk} skips
     * the chunk until a later call reads the chunk, or until the file can be read and doesn't have the chunk. When a
     * record is damaged, {@link #writeChunk} replaces the chunk.
     */
    @Nullable
    public NBTTagCompound loadChunk(int chunkX, int chunkZ) throws IOException {
        long position = ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ);
        NBTTagCompound failedSave = copyFailedSave(position);
        if (failedSave != null) {
            return failedSave;
        }
        try {
            NBTTagCompound chunkTag = mergeRecords(chunkX, chunkZ, palettizedFolder.read(chunkX, chunkZ));
            unreadChunks.remove(position);
            return chunkTag;
        } catch (DamagedRecordException exception) {
            // the record stays damaged, and the game generates the chunk again. Let writeChunk() save that chunk
            unreadChunks.remove(position);
            throw exception;
        } catch (IOException exception) {
            unreadChunks.add(position);
            throw exception;
        }
    }

    /**
     * Returns the NBT of the chunk, or null when the chunk isn't saved. A damaged record is logged and left out.
     *
     * @throws IOException if the file can't be read, or the {@link RecordKey#COLUMN} record or the record with the tags
     *                     of the sections is damaged
     */
    @Nullable
    public NBTTagCompound readChunk(int chunkX, int chunkZ) throws IOException {
        NBTTagCompound failedSave = copyFailedSave(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ));
        return failedSave != null ? failedSave : mergeRecords(chunkX, chunkZ, palettizedFolder.read(chunkX, chunkZ));
    }

    @Nullable
    private NBTTagCompound copyFailedSave(long position) {
        NBTTagCompound failedSave = failedSaves.get(position);
        try {
            return failedSave != null ? (NBTTagCompound) failedSave.copy() : null;
        } catch (RuntimeException exception) {
            // the game can change an item's compound during copy()
            Palettized.LOG.error(
                "chunk.save.copy.failed folder={} chunkX={} chunkZ={}",
                dimensionFolder,
                (int) position,
                (int) (position >> Integer.SIZE),
                exception);
            return null;
        }
    }

    @Nullable
    private NBTTagCompound mergeRecords(int chunkX, int chunkZ, List<StoredRecord> records) throws IOException {
        return records.isEmpty() ? null : ChunkRecords.merge(chunkX, chunkZ, decompress(chunkX, 0, chunkZ, records));
    }

    /**
     * A damaged record is logged and left out, except the {@link RecordKey#COLUMN} record. The next save replaces the
     * record, so a copy of its file is kept.
     *
     * @param sectionY the y in the world of a section whose zone file has the records
     */
    private Map<RecordKey, byte[]> decompress(int chunkX, int sectionY, int chunkZ, List<StoredRecord> records)
        throws IOException {
        Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
        for (StoredRecord record : records) {
            try {
                payloads.put(record.key(), record.decompress());
            } catch (IOException exception) {
                if (record.key()
                    .equals(RecordKey.COLUMN)) {
                    // the game generates the chunk again, and a save replaces the column and the sections. Copy the
                    // region file and the zone file
                    palettizedFolder.keepDamagedCopy(chunkX, sectionY, chunkZ, record.key());
                    palettizedFolder.keepDamagedCopy(chunkX, sectionY, chunkZ, RecordKey.createTerrain(0));
                    throw exception;
                }
                Palettized.LOG.error(
                    "record.damaged folder={} chunkX={} chunkZ={} record={}",
                    dimensionFolder,
                    chunkX,
                    chunkZ,
                    record.key(),
                    exception);
                palettizedFolder.keepDamagedCopy(chunkX, sectionY, chunkZ, record.key());
            }
        }
        return payloads;
    }

    /**
     * Appends the records of the chunk that changed. The sections above the height of the world stay as they are. A
     * chunk that can't be written is kept in memory, and {@link #retryFailedSaves} writes it later.
     *
     * @throws IOException if too many chunks wait for a retry
     */
    public void writeChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
        final int MAX_FAILED_SAVES = 1024;
        long position = ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ);
        if (unreadChunks.contains(position) && canFileHaveChunk(chunkX, chunkZ)) {
            Palettized.LOG.error("chunk.save.skipped folder={} chunkX={} chunkZ={}", dimensionFolder, chunkX, chunkZ);
            return;
        }
        // canLoadChunk() returns false for a chunk that isn't in the file, and doesn't remove the position. Remove the
        // position here
        unreadChunks.remove(position);
        synchronized (failedSaves) {
            try {
                appendChunk(chunkX, chunkZ, chunkTag);
                failedSaves.remove(position);
            } catch (IOException | RuntimeException exception) {
                if (failedSaves.size() >= MAX_FAILED_SAVES && !failedSaves.containsKey(position)) {
                    throw exception;
                }
                failedSaves.put(position, chunkTag);
                Palettized.LOG.error(
                    "chunk.save.failed folder={} chunkX={} chunkZ={}",
                    dimensionFolder,
                    chunkX,
                    chunkZ,
                    exception);
                // the NBT shares item compounds with the game, so appendChunk() and copy() can throw unchecked
                // exceptions. The first put() is for a copy() that throws
                failedSaves.put(position, (NBTTagCompound) chunkTag.copy());
            }
        }
    }

    public boolean canFileHaveChunk(int chunkX, int chunkZ) {
        try {
            return palettizedFolder.hasChunk(chunkX, chunkZ);
        } catch (IOException exception) {
            Palettized.LOG
                .error("chunk.find.failed folder={} chunkX={} chunkZ={}", dimensionFolder, chunkX, chunkZ, exception);
            return true;
        }
    }

    /** Throws when the write fails. {@link #writeChunk} retries it later. */
    void appendChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
        Map<RecordKey, byte[]> payloads = ChunkRecords.split(chunkTag, DataRegistry.getRegisteredManagers());
        palettizedFolder.write(chunkX, chunkZ, payloads, key -> key.sectionY() < ChunkRecords.SECTIONS);
    }

    public List<ChunkCoordIntPair> listChunks() throws IOException {
        return palettizedFolder.listChunks();
    }

    /**
     * Returns the NBT of the whole column that {@link #writeColumn} or {@link #writeChunk} wrote, or null when no chunk
     * is saved at the position. The NBT doesn't have sections, entities, tile entities or tile ticks.
     *
     * @throws IOException if the file can't be read, or the {@link RecordKey#COLUMN} record is damaged
     */
    @Nullable
    public NBTTagCompound readColumn(int chunkX, int chunkZ) throws IOException {
        ChunkCoordIntPair column = new ChunkCoordIntPair(chunkX, chunkZ);
        return readColumns(Collections.singletonList(column)).get(column);
    }

    /**
     * Returns the NBT of each whole column as {@link #readColumn} does, by the chunk's position. A position without a
     * saved chunk has no entry. The columns of one region file are read together.
     */
    public Map<ChunkCoordIntPair, NBTTagCompound> readColumns(Collection<ChunkCoordIntPair> columns)
        throws IOException {
        Map<ChunkCoordIntPair, NBTTagCompound> columnTags = new HashMap<>();
        for (Map.Entry<ChunkCoordIntPair, List<StoredRecord>> records : palettizedFolder.readColumns(columns)
            .entrySet()) {
            ChunkCoordIntPair column = records.getKey();
            columnTags.put(
                column,
                ChunkRecords.mergeColumn(decompress(column.chunkXPos, 0, column.chunkZPos, records.getValue())));
        }
        return columnTags;
    }

    /**
     * Writes the NBT of a whole column, which makes a chunk saved at the position. {@code Level.Sections} and the
     * entities, the tile entities and the tile ticks in {@code Level} aren't written.
     */
    public void writeColumn(int chunkX, int chunkZ, NBTTagCompound columnTag) throws IOException {
        writeColumns(Collections.singletonMap(new ChunkCoordIntPair(chunkX, chunkZ), columnTag));
    }

    /**
     * Writes each whole column as {@link #writeColumn} does. The columns of one region file are one batch.
     *
     * @param columnTags the tag of each column by the chunk's position
     */
    public void writeColumns(Map<ChunkCoordIntPair, NBTTagCompound> columnTags) throws IOException {
        hasSectionSaves = true;
        Map<ChunkCoordIntPair, Map<RecordKey, byte[]>> columns = new LinkedHashMap<>();
        for (Map.Entry<ChunkCoordIntPair, NBTTagCompound> column : columnTags.entrySet()) {
            columns.put(
                column.getKey(),
                ChunkRecords.splitColumn(column.getValue(), DataRegistry.getRegisteredManagers()));
        }
        palettizedFolder.writeColumns(columns, key -> true);
    }

    /** @param sectionY the section's y in the world. A world of vanilla's height has the sections 0 to 15 */
    public boolean hasSection(int sectionX, int sectionY, int sectionZ) throws IOException {
        return palettizedFolder.hasSection(sectionX, sectionY, sectionZ);
    }

    /**
     * Returns the NBT of one section in the layout of {@link #writeSection}, or null when the section isn't saved. A
     * section of air in full skylight doesn't have the tag {@code Palettized}. A damaged record is logged and left out.
     *
     * @param sectionY the section's y in the world
     * @throws IOException if the file can't be read, or the record with the tags of the section is damaged
     */
    @Nullable
    public NBTTagCompound readSection(int sectionX, int sectionY, int sectionZ) throws IOException {
        ChunkPosition section = new ChunkPosition(sectionX, sectionY, sectionZ);
        return readSections(Collections.singletonList(section)).get(section);
    }

    /**
     * Returns the NBT of each saved section as {@link #readSection} does, by the section's position. A section that
     * isn't saved has no entry. The sections of one zone file are read together.
     */
    public Map<ChunkPosition, NBTTagCompound> readSections(Collection<ChunkPosition> sections) throws IOException {
        Map<ChunkPosition, NBTTagCompound> sectionTags = new HashMap<>();
        for (Map.Entry<ChunkPosition, List<StoredRecord>> records : palettizedFolder.readSections(sections)
            .entrySet()) {
            ChunkPosition section = records.getKey();
            sectionTags.put(
                section,
                ChunkRecords.mergeSection(
                    PalettizedFolder.getSectionInZone(section.chunkPosY),
                    decompress(section.chunkPosX, section.chunkPosY, section.chunkPosZ, records.getValue())));
        }
        return sectionTags;
    }

    /**
     * Writes the NBT of one section, and replaces what was saved of the section.
     *
     * @param sectionY   the section's y in the world
     * @param sectionTag a tag as in {@code Level.Sections}, which can also have the {@code Entities}, the
     *                   {@code TileEntities} and the {@code TileTicks} of the section. The terrain is read from the tag
     *                   {@code Palettized}
     */
    public void writeSection(int sectionX, int sectionY, int sectionZ, NBTTagCompound sectionTag) throws IOException {
        writeSections(Collections.singletonMap(new ChunkPosition(sectionX, sectionY, sectionZ), sectionTag));
    }

    /**
     * Writes each section as {@link #writeSection} does. The sections of one zone file are one batch.
     *
     * @param sectionTags the tag of each section by its position, as in {@link #listSections}
     */
    public void writeSections(Map<ChunkPosition, NBTTagCompound> sectionTags) throws IOException {
        hasSectionSaves = true;
        Map<ChunkPosition, Map<RecordKey, byte[]>> sections = new LinkedHashMap<>();
        for (Map.Entry<ChunkPosition, NBTTagCompound> section : sectionTags.entrySet()) {
            sections.put(
                section.getKey(),
                ChunkRecords.splitSection(
                    PalettizedFolder.getSectionInZone(section.getKey().chunkPosY),
                    section.getValue(),
                    DataRegistry.getRegisteredManagers()));
        }
        palettizedFolder.writeSections(sections);
    }

    /** Returns the position of each saved section. */
    public List<ChunkPosition> listSections() throws IOException {
        return palettizedFolder.listSections();
    }

    /** @throws IllegalArgumentException if {@code fileName} isn't the name of a region file or a zone file */
    public int copyChunks(String fileName, Collection<ChunkCoordIntPair> chunks, File target) throws IOException {
        FilePosition position = FilePosition.parse(fileName);
        if (position == null) {
            throw new IllegalArgumentException(
                "File name " + fileName + " (expected a name such as r.0.-1.palettized or z.0.0.-1.palettized)");
        }
        return palettizedFolder.copyChunks(position, chunks, target.toPath());
    }

    /** Forces each finished write to disk, and waits until that is done. */
    public void flush() throws IOException {
        palettizedFolder.flush();
    }

    /**
     * Flushes the files of the loader's dimension once the file IO thread has written the chunks of this save. A
     * dimension with column or section saves is also flushed now.
     */
    public static void endSave(AnvilChunkLoader loader) {
        ChunkStorage storage = of(loader.chunkSaveLocation);
        if (storage.hasSectionSaves) {
            storage.finishSave();
        }
        storage.saveEnded.set(true);
        // a save without a changed chunk doesn't queue the loader
        ThreadedFileIOBase.threadedIOInstance.queueIO(loader);
    }

    /** Finishes a save that {@link #endSave} ended. Call when no chunk of the dimension waits for its save. */
    public void onQueueEmpty() {
        if (saveEnded.getAndSet(false)) {
            finishSave();
        }
    }

    private void finishSave() {
        MAINTENANCE.execute(() -> {
            // close() follows, and forces the files to disk
            if (isServerStopping()) {
                return;
            }
            retryFailedSaves();
            palettizedFolder.finishSave();
        });
    }

    private static boolean isServerStopping() {
        MinecraftServer server = MinecraftServer.getServer();
        return server != null && !server.isServerRunning();
    }

    private void retryFailedSaves() {
        for (long position : failedSaves.keySet()) {
            // the lock keeps a newer save of the chunk from being written first
            synchronized (failedSaves) {
                NBTTagCompound chunkTag = failedSaves.get(position);
                if (chunkTag == null) {
                    continue;
                }
                int chunkX = (int) position;
                int chunkZ = (int) (position >> Integer.SIZE);
                try {
                    appendChunk(chunkX, chunkZ, chunkTag);
                    failedSaves.remove(position);
                } catch (IOException | RuntimeException exception) {
                    // unchecked when the game changes an item's compound during the retry
                    Palettized.LOG.error(
                        "chunk.retry.failed folder={} chunkX={} chunkZ={}",
                        dimensionFolder,
                        chunkX,
                        chunkZ,
                        exception);
                }
            }
        }
    }

    void closeNow() throws IOException {
        try {
            palettizedFolder.flush();
        } finally {
            palettizedFolder.close();
        }
    }

    /** Compacts and closes the files without a wait. A later read or write opens a file again. */
    public void close() {
        if (filesToCompact == 0 && isServerStopping()) {
            filesToCompact = countFilesToCompact();
        }
        MAINTENANCE.execute(() -> {
            retryFailedSaves();
            palettizedFolder.close();
        });
    }

    private static int countFilesToCompact() {
        int files = 0;
        for (ChunkStorage storage : STORAGES.values()) {
            files += storage.palettizedFolder.countFilesToCompact();
        }
        return files;
    }

    /** Returns null unless a stopping server has files to compact. */
    @Nullable
    public static CloseProgress getCloseProgress() {
        int files = filesToCompact;
        if (files == 0) {
            return null;
        }
        return new CloseProgress(Math.max(0, files - countFilesToCompact()), files);
    }

    /** Closes the files of every dimension, and waits until the compactions are done. */
    public static void closeAll() {
        for (ChunkStorage storage : STORAGES.values()) {
            storage.close();
            // a new world can have the folder of a deleted world
            MAINTENANCE.execute(() -> {
                storage.unreadChunks.clear();
                storage.failedSaves.clear();
            });
        }
        try {
            // the storages stay, because a second storage of a folder would open the files twice
            MAINTENANCE.submit(() -> {})
                .get();
        } catch (ExecutionException exception) {
            throw new IllegalStateException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread()
                .interrupt();
        } finally {
            filesToCompact = 0;
        }
    }

    @Desugar
    public record CloseProgress(int compactedFiles, int files) {

        public int getPercent() {
            return 100 * compactedFiles / files;
        }
    }
}
