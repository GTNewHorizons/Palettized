package com.armisael.palettized.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraftforge.common.util.Constants;

import org.apache.logging.log4j.Level;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.section.TerrainFormat;
import com.github.bsideup.jabel.Desugar;
import com.google.common.io.ByteStreams;

/**
 * Rewrites the sections of every region file of a save from EndlessIDs' format into palettes. Each thread converts one
 * region file at a time, into a packed copy that replaces the file. A file whose copy fails to write or read back stays
 * as it was, and counts as failed.
 */
public final class WorldConversion {

    // the loading screen reads the pass that runs now from the client thread. A pass runs while the server loads a
    // world, so one pass runs at a time
    @Nullable
    private static volatile RunningPass runningPass;

    private WorldConversion() {}

    /** Converts every region file of the save. A save directory that can't be listed counts as one failed file. */
    public static PassResult convert(Path saveDirectory) {
        List<Path> regionFiles;
        try {
            regionFiles = findRegionFiles(saveDirectory);
        } catch (IOException | UncheckedIOException exception) {
            Palettized.LOG.error("pass.directory.unreadable directory={}", saveDirectory, exception);
            Tally tally = new Tally();
            tally.failedFiles.incrementAndGet();
            return tally.toResult(0);
        }
        Palettized.LOG.info("pass.start regionFiles={}", regionFiles.size());
        long startNanos = System.nanoTime();
        Tally tally = new Tally();
        runningPass = new RunningPass(tally, regionFiles.size(), startNanos);
        try {
            convertRegionFiles(regionFiles, tally);
        } finally {
            runningPass = null;
        }
        PassResult result = tally.toResult(regionFiles.size());
        Level level = result.unreadableChunks() == 0 && result.failedFiles() == 0 ? Level.INFO : Level.WARN;
        Palettized.LOG.log(
            level,
            "pass.done regionFiles={} rewrittenChunks={} unreadableChunks={} failedFiles={} seconds={}",
            result.regionFiles(),
            result.rewrittenChunks(),
            result.unreadableChunks(),
            result.failedFiles(),
            TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startNanos));
        return result;
    }

    /** Returns the progress of the pass that runs now, or null when no pass runs. */
    @Nullable
    public static PassProgress getProgress() {
        RunningPass pass = runningPass;
        if (pass == null) {
            return null;
        }
        return new PassProgress(
            pass.tally().doneFiles.get(),
            pass.regionFiles(),
            pass.tally().rewrittenChunks.sum(),
            TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - pass.startNanos()));
    }

    private static void convertRegionFiles(List<Path> regionFiles, Tally tally) {
        final long PROGRESS_SECONDS = 5;
        ExecutorService pool = Executors.newFixedThreadPool(
            Runtime.getRuntime()
                .availableProcessors(),
            WorldConversion::createThread);
        List<Future<?>> tasks = new ArrayList<>();
        for (Path regionFile : regionFiles) {
            tasks.add(pool.submit(() -> {
                convertRegionFile(regionFile, tally);
                return null;
            }));
        }
        pool.shutdown();
        try {
            while (!pool.awaitTermination(PROGRESS_SECONDS, TimeUnit.SECONDS)) {
                Palettized.LOG.info(
                    "pass.progress regionFiles={}/{} rewrittenChunks={}",
                    tally.doneFiles.get(),
                    regionFiles.size(),
                    tally.rewrittenChunks.sum());
            }
            for (int i = 0; i < tasks.size(); i++) {
                checkTask(tasks.get(i), regionFiles.get(i), tally);
            }
        } catch (InterruptedException exception) {
            pool.shutdownNow();
            Thread.currentThread()
                .interrupt();
            tally.failedFiles.incrementAndGet();
        }
    }

    private static List<Path> findRegionFiles(Path saveDirectory) throws IOException {
        try (Stream<Path> paths = Files.walk(saveDirectory)) {
            return paths.filter(WorldConversion::isRegionFile)
                .collect(Collectors.toList());
        }
    }

    // matches:
    // `r.0.0.mca`
    // `r.-3.12.mca`
    // rejects:
    // `r.0.0.mcr`
    private static final Pattern REGION_FILE_NAME = Pattern.compile("r\\.-?\\d+\\.-?\\d+\\.mca");

    // the game and mods save the chunks of each dimension in a folder named region
    private static boolean isRegionFile(Path path) {
        final String REGION_FOLDER = "region";
        Path parent = path.getParent();
        return parent != null && parent.getFileName()
            .toString()
            .equals(REGION_FOLDER)
            && REGION_FILE_NAME.matcher(
                path.getFileName()
                    .toString())
                .matches()
            && Files.isRegularFile(path);
    }

    private static Thread createThread(Runnable task) {
        Thread thread = new Thread(task, "Palettized conversion");
        thread.setDaemon(true);
        return thread;
    }

    private static void checkTask(Future<?> task, Path regionFile, Tally tally) throws InterruptedException {
        try {
            task.get();
        } catch (ExecutionException exception) {
            tally.failedFiles.incrementAndGet();
            Palettized.LOG.error("pass.file.failed file={}", regionFile, exception.getCause());
        }
    }

    private static void convertRegionFile(Path regionFile, Tally tally) throws IOException {
        try {
            new RegionConversion(regionFile, tally).run();
        } finally {
            tally.doneFiles.incrementAndGet();
        }
    }

    @Desugar
    public record PassResult(int regionFiles, long rewrittenChunks, long unreadableChunks, int failedFiles) {}

    @Desugar
    public record PassProgress(int doneFiles, int regionFiles, long rewrittenChunks, long seconds) {

        public int getPercent() {
            final int ALL = 100;
            return regionFiles == 0 ? ALL : ALL * doneFiles / regionFiles;
        }
    }

    @Desugar
    private record RunningPass(Tally tally, int regionFiles, long startNanos) {}

    /**
     * Converts one region file into a packed copy beside the file, and moves the copy over the file once vanilla's
     * {@link RegionFile} reads the copy back. In the copy, each record follows the one before it, so the copy has no
     * unused sectors. A file without a chunk to convert stays as it is.
     */
    private static final class RegionConversion {

        private static final int SECTOR_BYTES = 4096;
        private static final int CHUNKS_PER_SIDE = 32;
        private static final int CHUNKS = CHUNKS_PER_SIDE * CHUNKS_PER_SIDE;
        // a sector of chunk locations, then a sector of timestamps
        private static final int HEADER_SECTORS = 2;
        // a location has the sector count in its low byte. Hodgepodge saves a chunk of more sectors with the count 255
        private static final int MAX_RECORD_SECTORS = 255;
        private static final int SECTOR_COUNT_BITS = 8;
        private static final int SECTOR_COUNT_MASK = 0xFF;
        private static final byte GZIP = 1;
        private static final byte ZLIB = 2;

        private final Path regionFile;
        private final Path packedFile;
        private final Tally tally;
        private final int[] locations = new int[CHUNKS];
        private final int[] timestamps = new int[CHUNKS];
        private final int[] packedLocations = new int[CHUNKS];
        // the chunks with sections that this conversion rewrote
        private final boolean[] converted = new boolean[CHUNKS];

        RegionConversion(Path regionFile, Tally tally) {
            this.regionFile = regionFile;
            this.packedFile = regionFile.resolveSibling(regionFile.getFileName() + ".palettized.tmp");
            this.tally = tally;
        }

        void run() throws IOException {
            try {
                int convertedChunks;
                try (FileChannel source = FileChannel.open(regionFile, StandardOpenOption.READ)) {
                    // a file shorter than the two header sectors doesn't have a whole header to convert
                    if (source.size() < HEADER_SECTORS * SECTOR_BYTES) {
                        return;
                    }
                    IntBuffer header = readFully(source, 0, HEADER_SECTORS * SECTOR_BYTES).asIntBuffer();
                    header.get(locations)
                        .get(timestamps);
                    convertedChunks = writePackedCopy(source);
                }
                if (convertedChunks == 0) {
                    return;
                }
                checkPackedCopy();
                Files.move(packedFile, regionFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                tally.rewrittenChunks.add(convertedChunks);
            } finally {
                Files.deleteIfExists(packedFile);
            }
        }

        private int writePackedCopy(FileChannel source) throws IOException {
            int convertedChunks = 0;
            int nextSector = HEADER_SECTORS;
            try (FileChannel packed = FileChannel.open(
                packedFile,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE)) {
                for (int chunk = 0; chunk < CHUNKS; chunk++) {
                    byte[] sectors = readSectors(source, chunk);
                    if (sectors == null) {
                        continue;
                    }
                    byte[] record = convertRecord(sectors, chunk);
                    convertedChunks += converted[chunk] ? 1 : 0;
                    int recordSectors = (record.length + SECTOR_BYTES - 1) / SECTOR_BYTES;
                    // for a location with the count 255, Hodgepodge's `RegionFile` reads (length + 4) / 4096 + 1
                    // sectors, one more than a record that fills its last sector takes
                    if (recordSectors >= MAX_RECORD_SECTORS) {
                        recordSectors = record.length / SECTOR_BYTES + 1;
                    }
                    packed.write(ByteBuffer.wrap(record), (long) nextSector * SECTOR_BYTES);
                    packedLocations[chunk] = nextSector << SECTOR_COUNT_BITS
                        | Math.min(recordSectors, MAX_RECORD_SECTORS);
                    nextSector += recordSectors;
                }
                long end = (long) nextSector * SECTOR_BYTES;
                // the last record fills its last sector only in part
                if (packed.size() < end) {
                    packed.write(ByteBuffer.allocate(1), end - 1);
                }
                ByteBuffer header = ByteBuffer.allocate(HEADER_SECTORS * SECTOR_BYTES);
                header.asIntBuffer()
                    .put(packedLocations)
                    .put(timestamps);
                packed.write(header, 0);
                packed.force(true);
            }
            return convertedChunks;
        }

        /**
         * Returns the sectors at the chunk's location, or null for a chunk without a location. A location outside the
         * file or without sectors has no bytes to keep, and vanilla's RegionFile doesn't read the chunk either.
         */
        @Nullable
        private byte[] readSectors(FileChannel source, int chunk) throws IOException {
            int location = locations[chunk];
            if (location == 0) {
                return null;
            }
            int firstSector = location >>> SECTOR_COUNT_BITS;
            long start = (long) firstSector * SECTOR_BYTES;
            long sectorBytes = countSectors(source, location, start) * SECTOR_BYTES;
            if (firstSector < HEADER_SECTORS || sectorBytes == 0 || start + sectorBytes > source.size()) {
                tally.unreadableChunks.increment();
                Palettized.LOG.debug("pass.location.damaged file={} chunk={} location={}", regionFile, chunk, location);
                return null;
            }
            return readFully(source, start, (int) sectorBytes).array();
        }

        // for a location with the count 255, Hodgepodge's RegionFile computes the sector count (length + 4) / 4096 + 1
        // from the record's length
        private static long countSectors(FileChannel source, int location, long start) throws IOException {
            int sectorCount = location & SECTOR_COUNT_MASK;
            if (sectorCount < MAX_RECORD_SECTORS || start + Integer.BYTES > source.size()) {
                return sectorCount;
            }
            int length = readFully(source, start, Integer.BYTES).getInt();
            return length > 0 ? ((long) length + Integer.BYTES) / SECTOR_BYTES + 1 : sectorCount;
        }

        /**
         * Returns the record to write for the chunk. A chunk with sections in EndlessIDs' format gets a new record, and
         * another chunk keeps its own bytes. A chunk whose length the game can't read keeps all of its sectors, and a
         * chunk whose NBT the game can't read keeps its record. A converted chunk that no longer fits in 255 sectors
         * keeps its record too.
         */
        private byte[] convertRecord(byte[] sectors, int chunk) {
            int length = ByteBuffer.wrap(sectors)
                .getInt();
            if (length <= 0 || length > sectors.length - Integer.BYTES) {
                reportUnreadable(
                    chunk,
                    new IOException(
                        "Record length " + length
                            + " in "
                            + sectors.length
                            + " bytes of sectors (expected 1 to "
                            + (sectors.length - Integer.BYTES)
                            + ")"));
                return sectors;
            }
            byte[] record = Arrays.copyOf(sectors, Integer.BYTES + length);
            NBTTagCompound chunkTag;
            try {
                chunkTag = readChunkTag(record);
            } catch (IOException | RuntimeException exception) {
                // for a damaged tag in a record that decompresses, vanilla's NBT reader throws ReportedException,
                // NullPointerException or NegativeArraySizeException
                reportUnreadable(chunk, exception);
                return record;
            }
            if (convertSections(chunkTag) == 0) {
                return record;
            }
            byte[] convertedRecord = writeRecord(chunkTag);
            // only Hodgepodge's RegionFile reads a chunk of more than 255 sectors, so a chunk that fits in 255 sectors
            // keeps its record
            if (convertedRecord.length > MAX_RECORD_SECTORS * SECTOR_BYTES
                && sectors.length <= MAX_RECORD_SECTORS * SECTOR_BYTES) {
                return record;
            }
            converted[chunk] = true;
            return convertedRecord;
        }

        // the game generates a chunk again when the game can't read the chunk. The format doesn't change that, so the
        // pass keeps the chunk's bytes
        private void reportUnreadable(int chunk, Exception exception) {
            tally.unreadableChunks.increment();
            Palettized.LOG.debug("pass.chunk.unreadable file={} chunk={}", regionFile, chunk, exception);
        }

        /** @throws IOException if the compression type is unknown, or the compressed NBT is damaged */
        private static NBTTagCompound readChunkTag(byte[] record) throws IOException {
            final int DATA_START = Integer.BYTES + 1;
            InputStream data = new ByteArrayInputStream(record, DATA_START, record.length - DATA_START);
            byte compression = record[Integer.BYTES];
            InputStream decompressed;
            if (compression == GZIP) {
                decompressed = new GZIPInputStream(data);
            } else if (compression == ZLIB) {
                decompressed = new InflaterInputStream(data);
            } else {
                throw new IOException("Compression type " + compression + " (expected 1 or 2)");
            }
            // vanilla's NBT reader turns a damaged stream into an unchecked ReportedException with a crash report.
            // Decompressing the whole record first fails with an IOException here
            byte[] nbt;
            try (InputStream in = decompressed) {
                nbt = ByteStreams.toByteArray(in);
            }
            return CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(nbt)));
        }

        private static int convertSections(NBTTagCompound chunkTag) {
            NBTTagList sections = readSections(chunkTag);
            int convertedSections = 0;
            for (int i = 0; i < sections.tagCount(); i++) {
                NBTTagCompound sectionTag = sections.getCompoundTagAt(i);
                if (!TerrainFormat.hasTerrain(sectionTag)) {
                    byte[] terrain = TerrainFormat.readSectionTag(sectionTag);
                    TerrainFormat.removeTags(sectionTag);
                    sectionTag.setByteArray(TerrainFormat.TAG, terrain);
                    convertedSections++;
                }
            }
            return convertedSections;
        }

        private static NBTTagList readSections(NBTTagCompound chunkTag) {
            return chunkTag.getCompoundTag("Level")
                .getTagList("Sections", Constants.NBT.TAG_COMPOUND);
        }

        // vanilla's RegionFile writes the same header and zlib compression
        private static byte[] writeRecord(NBTTagCompound chunkTag) {
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(compressed))) {
                CompressedStreamTools.write(chunkTag, out);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
            byte[] data = compressed.toByteArray();
            return ByteBuffer.allocate(Integer.BYTES + 1 + data.length)
                .putInt(data.length + 1)
                .put(ZLIB)
                .put(data)
                .array();
        }

        /**
         * Reads the copy with vanilla's RegionFile. The game reads region files with the same class.
         *
         * @throws IOException if a converted chunk reads back without palettes in every section, or another chunk of
         *                     the copy is missing
         */
        private void checkPackedCopy() throws IOException {
            RegionFile region = new RegionFile(packedFile.toFile());
            try {
                for (int chunk = 0; chunk < CHUNKS; chunk++) {
                    int x = chunk % CHUNKS_PER_SIDE;
                    int z = chunk / CHUNKS_PER_SIDE;
                    boolean readBack = converted[chunk] ? hasPalettes(readChunk(region, x, z))
                        : packedLocations[chunk] == 0 || region.isChunkSaved(x, z);
                    if (!readBack) {
                        throw new IOException("Chunk " + chunk + " of " + packedFile + " doesn't read back");
                    }
                }
            } finally {
                region.close();
            }
        }

        @Nullable
        private static NBTTagCompound readChunk(RegionFile region, int x, int z) throws IOException {
            DataInputStream in = region.getChunkDataInputStream(x, z);
            if (in == null) {
                return null;
            }
            try (DataInputStream chunkIn = in) {
                return CompressedStreamTools.read(chunkIn);
            }
        }

        private static boolean hasPalettes(@Nullable NBTTagCompound chunkTag) {
            if (chunkTag == null) {
                return false;
            }
            NBTTagList sections = readSections(chunkTag);
            for (int i = 0; i < sections.tagCount(); i++) {
                if (!TerrainFormat.hasTerrain(sections.getCompoundTagAt(i))) {
                    return false;
                }
            }
            return true;
        }

        private static ByteBuffer readFully(FileChannel source, long position, int length) throws IOException {
            ByteBuffer buffer = ByteBuffer.allocate(length);
            while (buffer.hasRemaining()) {
                if (source.read(buffer, position + buffer.position()) < 0) {
                    throw new EOFException("End of file at " + (position + buffer.position()));
                }
            }
            buffer.flip();
            return buffer;
        }
    }

    private static final class Tally {

        final AtomicInteger doneFiles = new AtomicInteger();
        final AtomicInteger failedFiles = new AtomicInteger();
        final LongAdder rewrittenChunks = new LongAdder();
        final LongAdder unreadableChunks = new LongAdder();

        PassResult toResult(int regionFiles) {
            return new PassResult(regionFiles, rewrittenChunks.sum(), unreadableChunks.sum(), failedFiles.get());
        }
    }
}
