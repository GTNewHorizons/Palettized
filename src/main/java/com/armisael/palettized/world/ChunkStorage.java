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

/** Reads and writes the saved chunks of one dimension. */
public final class ChunkStorage {

    static final String FOLDER = "region";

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
    // chunks whose file couldn't be read. A save of the regenerated chunk would replace the chunk in the file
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

    public static ChunkStorage of(File dimensionFolder) {
        // two paths of one folder would open a file twice, and each would miss the writes of the other
        Path path = dimensionFolder.toPath()
            .toAbsolutePath()
            .normalize();
        return STORAGES.computeIfAbsent(path, ChunkStorage::new);
    }

    /** Returns false, and logs, when the file can't be read. */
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

    /** When the file can't be read, {@link #writeChunk} skips the chunk to keep the one in the file. */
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

    /** A damaged record is logged and left out, but a damaged column or damaged section tags throw. */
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

    /** Leaves damaged records out, except the column. The next save replaces them, so their file is copied. */
    private Map<RecordKey, byte[]> decompress(int chunkX, int sectionY, int chunkZ, List<StoredRecord> records)
        throws IOException {
        Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
        for (StoredRecord record : records) {
            try {
                payloads.put(record.key(), record.decompress());
            } catch (IOException exception) {
                if (record.key()
                    .equals(RecordKey.COLUMN)) {
                    // the game generates the chunk again, and its save replaces the column and the sections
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

    /** A save that fails waits for {@link #retryFailedSaves}. Throws when too many saves wait. */
    public void writeChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
        final int MAX_FAILED_SAVES = 1024;
        long position = ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ);
        if (unreadChunks.contains(position) && canFileHaveChunk(chunkX, chunkZ)) {
            Palettized.LOG.error("chunk.save.skipped folder={} chunkX={} chunkZ={}", dimensionFolder, chunkX, chunkZ);
            return;
        }
        // canLoadChunk() doesn't remove the position of a chunk that isn't in the file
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

    void appendChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
        Map<RecordKey, byte[]> payloads = ChunkRecords.split(chunkTag, DataRegistry.getRegisteredManagers());
        palettizedFolder.write(chunkX, chunkZ, payloads, key -> key.sectionY() < ChunkRecords.SECTIONS);
    }

    public List<ChunkCoordIntPair> listChunks() throws IOException {
        return palettizedFolder.listChunks();
    }

    /** Returns the NBT without sections, entities, tile entities and tile ticks, or null when the chunk isn't saved. */
    @Nullable
    public NBTTagCompound readColumn(int chunkX, int chunkZ) throws IOException {
        ChunkCoordIntPair column = new ChunkCoordIntPair(chunkX, chunkZ);
        return readColumns(Collections.singletonList(column)).get(column);
    }

    /** A column that isn't saved has no entry. */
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

    /** Makes the chunk saved. Sections, entities, tile entities and tile ticks aren't written. */
    public void writeColumn(int chunkX, int chunkZ, NBTTagCompound columnTag) throws IOException {
        writeColumns(Collections.singletonMap(new ChunkCoordIntPair(chunkX, chunkZ), columnTag));
    }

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

    /** @param sectionY the section's y in the world */
    public boolean hasSection(int sectionX, int sectionY, int sectionZ) throws IOException {
        return palettizedFolder.hasSection(sectionX, sectionY, sectionZ);
    }

    /** Returns null when the section isn't saved. Air in full skylight doesn't have the tag {@code Palettized}. */
    @Nullable
    public NBTTagCompound readSection(int sectionX, int sectionY, int sectionZ) throws IOException {
        ChunkPosition section = new ChunkPosition(sectionX, sectionY, sectionZ);
        return readSections(Collections.singletonList(section)).get(section);
    }

    /** A section that isn't saved has no entry. */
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

    /** @param sectionTag a tag as in {@code Level.Sections}, which can also have the section's entities and ticks */
    public void writeSection(int sectionX, int sectionY, int sectionZ, NBTTagCompound sectionTag) throws IOException {
        writeSections(Collections.singletonMap(new ChunkPosition(sectionX, sectionY, sectionZ), sectionTag));
    }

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

    public void flush() throws IOException {
        palettizedFolder.flush();
    }

    /** Flushes once the file IO thread has written the chunks of this save. Section saves don't use that thread. */
    public static void endSave(AnvilChunkLoader loader) {
        ChunkStorage storage = of(loader.chunkSaveLocation);
        if (storage.hasSectionSaves) {
            storage.finishSave();
        }
        storage.saveEnded.set(true);
        // a save without a changed chunk doesn't queue the loader
        ThreadedFileIOBase.threadedIOInstance.queueIO(loader);
    }

    /** Call when no chunk of the dimension waits for its save. */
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

    /** Doesn't wait. A later read or write opens a file again. */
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

    /** Waits until the files of every dimension are compacted and closed. */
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
