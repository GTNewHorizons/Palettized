package com.armisael.palettized.world;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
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
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.storage.ThreadedFileIOBase;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.worldformat.PalettizedFolder;
import com.armisael.palettized.worldformat.RecordKey;
import com.armisael.palettized.worldformat.StoredRecord;
import com.falsepattern.chunk.api.DataRegistry;

/**
 * Reads and writes the chunks of one dimension in its Palettized files. Flushes, compactions and closes run on a thread
 * of their own.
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

    private final Path dimensionFolder;
    private final PalettizedFolder palettizedFolder;
    // true from the end of a world save until its last chunk is written
    private final AtomicBoolean saveEnded = new AtomicBoolean();
    // the positions of chunks whose file couldn't be read. The game generates such a chunk again, and a save of the
    // generated chunk would replace the chunk in the file
    private final Set<Long> unreadChunks = ConcurrentHashMap.newKeySet();
    // the newest save of each chunk whose file couldn't be written, such as while another program has the file open.
    // The game doesn't save a chunk again until the chunk changes
    private final Map<Long, NBTTagCompound> failedSaves = new ConcurrentHashMap<>();

    private ChunkStorage(Path dimensionFolder) {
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
     * Returns the NBT of the chunk as {@link #readChunk} does, without a copy. When the chunk can't be read,
     * {@link #writeChunk} skips the chunk until a later call reads the chunk.
     */
    @Nullable
    public NBTTagCompound loadChunk(int chunkX, int chunkZ) throws IOException {
        long position = ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ);
        NBTTagCompound failedSave = failedSaves.get(position);
        if (failedSave != null) {
            return failedSave;
        }
        try {
            NBTTagCompound chunkTag = mergeRecords(chunkX, chunkZ, palettizedFolder.read(chunkX, chunkZ));
            unreadChunks.remove(position);
            return chunkTag;
        } catch (IOException exception) {
            unreadChunks.add(position);
            throw exception;
        }
    }

    /**
     * Returns the NBT of the chunk, or null when the chunk isn't saved. A damaged record is logged and left out.
     *
     * @throws IOException if the file can't be read, or the {@link RecordKey#COLUMN} record is damaged
     */
    @Nullable
    public NBTTagCompound readChunk(int chunkX, int chunkZ) throws IOException {
        NBTTagCompound failedSave = failedSaves.get(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ));
        return failedSave != null ? (NBTTagCompound) failedSave.copy()
            : mergeRecords(chunkX, chunkZ, palettizedFolder.read(chunkX, chunkZ));
    }

    @Nullable
    private NBTTagCompound mergeRecords(int chunkX, int chunkZ, List<StoredRecord> records) throws IOException {
        if (records.isEmpty()) {
            return null;
        }
        Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
        for (StoredRecord record : records) {
            try {
                payloads.put(record.key(), record.decompress());
            } catch (IOException exception) {
                if (record.key()
                    .equals(RecordKey.COLUMN)) {
                    throw exception;
                }
                Palettized.LOG.error(
                    "record.damaged folder={} chunkX={} chunkZ={} record={}",
                    dimensionFolder,
                    chunkX,
                    chunkZ,
                    record.key(),
                    exception);
            }
        }
        return ChunkRecords.merge(chunkX, chunkZ, payloads);
    }

    /**
     * Appends the records of the chunk that changed. The sections above the height of the world stay as they are. A
     * chunk whose file can't be written is kept in memory, and {@link #retryFailedSaves} writes it later.
     *
     * @throws IOException if too many chunks wait for their file
     */
    public void writeChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
        final int MAX_FAILED_SAVES = 1024;
        long position = ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ);
        if (unreadChunks.contains(position)) {
            Palettized.LOG.error("chunk.save.skipped folder={} chunkX={} chunkZ={}", dimensionFolder, chunkX, chunkZ);
            return;
        }
        synchronized (failedSaves) {
            try {
                appendChunk(chunkX, chunkZ, chunkTag);
                failedSaves.remove(position);
            } catch (IOException exception) {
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
            }
        }
    }

    private void appendChunk(int chunkX, int chunkZ, NBTTagCompound chunkTag) throws IOException {
        Map<RecordKey, byte[]> payloads = ChunkRecords.split(chunkTag, DataRegistry.getRegisteredManagers());
        palettizedFolder.write(chunkX, chunkZ, payloads, key -> key.sectionY() < ChunkRecords.SECTIONS);
    }

    public List<ChunkCoordIntPair> listChunks() throws IOException {
        return palettizedFolder.listChunks();
    }

    /** Flushes the files of the loader's dimension once the file IO thread has written the chunks of this save. */
    public static void endSave(AnvilChunkLoader loader) {
        of(loader.chunkSaveLocation).saveEnded.set(true);
        // a save without a changed chunk doesn't queue the loader
        ThreadedFileIOBase.threadedIOInstance.queueIO(loader);
    }

    /** Finishes a save that {@link #endSave} ended. Call when no chunk of the dimension waits for its save. */
    public void onQueueEmpty() {
        if (saveEnded.getAndSet(false)) {
            MAINTENANCE.execute(() -> {
                retryFailedSaves();
                palettizedFolder.finishSave();
            });
        }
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
                } catch (IOException exception) {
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

    /** Compacts and closes the files without a wait. A later read or write opens a file again. */
    public void close() {
        MAINTENANCE.execute(() -> {
            retryFailedSaves();
            palettizedFolder.close();
        });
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
        }
    }
}
