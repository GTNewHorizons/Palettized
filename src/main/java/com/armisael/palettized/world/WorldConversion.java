package com.armisael.palettized.world;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;

import org.apache.logging.log4j.Level;

import com.armisael.palettized.Palettized;
import com.armisael.palettized.api.IChunkConverter;
import com.armisael.palettized.biome.ColumnBiomes;
import com.armisael.palettized.section.TerrainFormat;
import com.armisael.palettized.worldformat.PalettizedFile;
import com.armisael.palettized.worldformat.PalettizedFolder;
import com.armisael.palettized.worldformat.PalettizedFolder.FilePosition;
import com.armisael.palettized.worldformat.RecordKey;
import com.armisael.palettized.worldformat.StoredRecord;
import com.github.bsideup.jabel.Desugar;
import com.google.common.io.ByteStreams;

/**
 * Converts each {@code .mca} file of a save into a region file and a zone file in the same folder. The {@code .mca}
 * files of a dimension are deleted once all of them are converted, except a file with a chunk that can't be read. When
 * a file fails, they stay, and the next pass converts only the chunks that the new files don't have.
 */
public final class WorldConversion {

    // the loading screen reads this from the client thread
    @Nullable
    private static volatile RunningPass runningPass;

    private WorldConversion() {}

    /** A save directory that can't be listed counts as one failed file. */
    public static PassResult convert(Path saveDirectory, Set<String> managers, List<IChunkConverter> converters) {
        return runPass(
            saveDirectory,
            WorldConversion::isAnvilRegion,
            (regionFile, tally) -> convertRegionFile(regionFile, managers, converters, tally));
    }

    /** Runs the converters on a world that is in Palettized's format already. */
    public static PassResult convertSavedChunks(Path saveDirectory, List<IChunkConverter> converters) {
        return runPass(
            saveDirectory,
            WorldConversion::isPalettizedRegion,
            (regionFile, tally) -> convertSavedRegion(regionFile, converters, tally));
    }

    private static PassResult runPass(Path saveDirectory, Predicate<String> isRegionName, FileConversion conversion) {
        List<Path> regionFiles;
        try {
            regionFiles = findRegionFiles(saveDirectory, isRegionName);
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
            convertRegionFiles(regionFiles, conversion, tally);
        } finally {
            runningPass = null;
        }
        PassResult result = tally.toResult(regionFiles.size());
        Level level = result.unreadableChunks() == 0 && result.failedFiles() == 0 ? Level.INFO : Level.WARN;
        Palettized.LOG.log(
            level,
            "pass.done regionFiles={} convertedChunks={} unreadableChunks={} failedFiles={} seconds={}",
            result.regionFiles(),
            result.convertedChunks(),
            result.unreadableChunks(),
            result.failedFiles(),
            TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startNanos));
        return result;
    }

    @Nullable
    public static PassProgress getProgress() {
        RunningPass pass = runningPass;
        if (pass == null) {
            return null;
        }
        return new PassProgress(
            pass.tally().doneFiles.get(),
            pass.regionFiles(),
            pass.tally().convertedChunks.sum(),
            TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - pass.startNanos()));
    }

    private static void convertRegionFiles(List<Path> regionFiles, FileConversion conversion, Tally tally) {
        final long PROGRESS_SECONDS = 5;
        ExecutorService pool = Executors.newFixedThreadPool(
            Runtime.getRuntime()
                .availableProcessors(),
            WorldConversion::createThread);
        for (Path regionFile : regionFiles) {
            tally.unconvertedFiles.computeIfAbsent(regionFile.getParent(), folder -> new AtomicInteger())
                .incrementAndGet();
        }
        List<Future<?>> tasks = new ArrayList<>();
        for (Path regionFile : regionFiles) {
            tasks.add(pool.submit(() -> {
                try {
                    conversion.convert(regionFile, tally);
                } finally {
                    tally.doneFiles.incrementAndGet();
                }
                return null;
            }));
        }
        pool.shutdown();
        try {
            while (!pool.awaitTermination(PROGRESS_SECONDS, TimeUnit.SECONDS)) {
                Palettized.LOG.info(
                    "pass.progress regionFiles={}/{} convertedChunks={}",
                    tally.doneFiles.get(),
                    regionFiles.size(),
                    tally.convertedChunks.sum());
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

    private static List<Path> findRegionFiles(Path saveDirectory, Predicate<String> isRegionName) throws IOException {
        try (Stream<Path> paths = Files.walk(saveDirectory, FileVisitOption.FOLLOW_LINKS)) {
            return paths.filter(path -> isRegionFile(path, isRegionName))
                .collect(Collectors.toList());
        }
    }

    // matches:
    // `r.0.0.mca`
    // `r.-3.12.mca`
    // rejects:
    // `r.0.0.mcr`
    private static final Pattern REGION_FILE_NAME = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private static boolean isAnvilRegion(String fileName) {
        return REGION_FILE_NAME.matcher(fileName)
            .matches();
    }

    private static boolean isPalettizedRegion(String fileName) {
        FilePosition position = FilePosition.parse(fileName);
        return position != null && position.isRegion();
    }

    private static boolean isRegionFile(Path path, Predicate<String> isRegionName) {
        final String REGION_FOLDER = "region";
        Path parent = path.getParent();
        return parent != null && parent.getFileName()
            .toString()
            .equals(REGION_FOLDER)
            && isRegionName.test(
                path.getFileName()
                    .toString())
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

    private static void convertRegionFile(Path regionFile, Set<String> managers, List<IChunkConverter> converters,
        Tally tally) throws IOException {
        new RegionConversion(regionFile, managers, converters, tally).run();
        // a failed file never counts as converted, so the old files of the folder stay
        if (tally.unconvertedFiles.get(regionFile.getParent())
            .decrementAndGet() == 0) {
            deleteOldFiles(regionFile.getParent(), tally.filesWithUnreadableChunks);
        }
    }

    private static void convertSavedRegion(Path regionFile, List<IChunkConverter> converters, Tally tally)
        throws IOException {
        FilePosition region = FilePosition.parse(
            regionFile.getFileName()
                .toString());
        int firstX = region.x() * RegionConversion.CHUNKS_PER_SIDE;
        int firstZ = region.z() * RegionConversion.CHUNKS_PER_SIDE;
        // one storage per region file, so the files of the whole dimension aren't open at once
        ChunkStorage storage = new ChunkStorage(
            regionFile.getParent()
                .getParent());
        try {
            // throws when the zone file can't be opened. The loop would skip its chunks as damaged
            storage.hasSection(firstX, 0, firstZ);
            for (int chunk = 0; chunk < RegionConversion.CHUNKS; chunk++) {
                int chunkX = firstX + chunk % RegionConversion.CHUNKS_PER_SIDE;
                int chunkZ = firstZ + chunk / RegionConversion.CHUNKS_PER_SIDE;
                if (!storage.hasChunk(chunkX, chunkZ)) {
                    continue;
                }
                NBTTagCompound chunkTag;
                try {
                    chunkTag = storage.readChunk(chunkX, chunkZ);
                } catch (IOException exception) {
                    tally.unreadableChunks.increment();
                    Palettized.LOG.warn("pass.chunk.unreadable file={} chunk={}", regionFile, chunk, exception);
                    continue;
                }
                RegionConversion.runConverters(converters, chunkX, chunkZ, chunkTag);
                storage.appendChunk(chunkX, chunkZ, chunkTag);
                tally.convertedChunks.increment();
            }
        } finally {
            storage.closeNow();
        }
    }

    private static void deleteOldFiles(Path folder, Set<Path> keptFiles) throws IOException {
        List<Path> paths;
        try (Stream<Path> found = Files.list(folder)) {
            paths = found
                .filter(path -> isRegionFile(path, WorldConversion::isAnvilRegion) && !keptFiles.contains(path))
                .collect(Collectors.toList());
        }
        for (Path path : paths) {
            Files.delete(path);
        }
    }

    @Desugar
    public record PassResult(int regionFiles, long convertedChunks, long unreadableChunks, int failedFiles) {}

    @Desugar
    public record PassProgress(int doneFiles, int regionFiles, long convertedChunks, long seconds) {

        public int getPercent() {
            final int ALL = 100;
            return regionFiles == 0 ? ALL : ALL * doneFiles / regionFiles;
        }
    }

    private interface FileConversion {

        void convert(Path regionFile, Tally tally) throws IOException;
    }

    @Desugar
    private record RunningPass(Tally tally, int regionFiles, long startNanos) {}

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
        private final int chunkX;
        private final int chunkZ;
        private final Target columns;
        private final Target sections;
        private final Set<String> managers;
        private final List<IChunkConverter> converters;
        private final Tally tally;
        private final int[] locations = new int[CHUNKS];
        // the number of records of each chunk in the two files
        private final int[] records = new int[CHUNKS];

        RegionConversion(Path regionFile, Set<String> managers, List<IChunkConverter> converters, Tally tally) {
            this.regionFile = regionFile;
            Matcher name = REGION_FILE_NAME.matcher(
                regionFile.getFileName()
                    .toString());
            if (!name.matches()) {
                throw new IllegalArgumentException("Region file " + regionFile + " (expected r.<x>.<z>.mca)");
            }
            Path folder = regionFile.getParent();
            this.chunkX = Integer.parseInt(name.group(1)) * CHUNKS_PER_SIDE;
            this.chunkZ = Integer.parseInt(name.group(2)) * CHUNKS_PER_SIDE;
            this.columns = new Target(
                folder.resolve(
                    FilePosition.ofRegion(chunkX, chunkZ)
                        .toFileName()));
            this.sections = new Target(
                folder.resolve(
                    FilePosition.ofZone(chunkX, 0, chunkZ)
                        .toFileName()));
            this.managers = managers;
            this.converters = converters;
            this.tally = tally;
        }

        /**
         * Palettized's files exist already after an interrupted pass, or when the world ran without Palettized for a
         * while and the game generated the chunks again as {@code .mca}. Their chunks stay, and only missing chunks are
         * added.
         */
        void run() throws IOException {
            Files.createDirectories(columns.path.getParent());
            int convertedChunks;
            try (FileChannel source = FileChannel.open(regionFile, StandardOpenOption.READ)) {
                if (source.size() < HEADER_SECTORS * SECTOR_BYTES) {
                    return;
                }
                readFully(source, 0, SECTOR_BYTES).asIntBuffer()
                    .get(locations);
                columns.prepare();
                sections.prepare();
                convertedChunks = writeFiles(source);
            }
            if (convertedChunks > 0) {
                checkFiles();
            }
            // the zone file first, because a chunk in the region file counts as converted
            sections.finish(convertedChunks > 0);
            columns.finish(convertedChunks > 0);
            tally.convertedChunks.add(convertedChunks);
        }

        private int writeFiles(FileChannel source) throws IOException {
            int convertedChunks = 0;
            int keptChunks = 0;
            try (PalettizedFile region = PalettizedFile.open(columns.written, false, managers);
                PalettizedFile zone = PalettizedFile.open(sections.written, true, managers)) {
                for (int chunk = 0; chunk < CHUNKS; chunk++) {
                    int x = chunk % CHUNKS_PER_SIDE;
                    int z = chunk / CHUNKS_PER_SIDE;
                    if (locations[chunk] != 0 && region.hasColumn(x, z)) {
                        keptChunks++;
                        continue;
                    }
                    Map<RecordKey, byte[]> payloads = readRecords(source, chunk);
                    if (payloads != null) {
                        PalettizedFolder.writeSections(zone, x, z, payloads, key -> true);
                        PalettizedFolder.writeColumn(region, x, z, payloads, key -> true);
                        records[chunk] = payloads.size();
                        convertedChunks++;
                    }
                }
                zone.compact(false);
                region.compact(false);
            }
            if (keptChunks > 0) {
                Palettized.LOG.warn("pass.chunks.kept file={} chunks={}", columns.path, keptChunks);
            }
            return convertedChunks;
        }

        /**
         * Returns null when the region file doesn't have the chunk or the chunk is damaged. The game generates such a
         * chunk again.
         */
        @Nullable
        private Map<RecordKey, byte[]> readRecords(FileChannel source, int chunk) throws IOException {
            byte[] sectors = readSectors(source, chunk);
            if (sectors == null) {
                return null;
            }
            NBTTagCompound chunkTag;
            try {
                chunkTag = readChunkTag(sectors);
                convertTerrain(chunkTag);
                ColumnBiomes.convertNbt(chunkTag.getCompoundTag(ChunkRecords.LEVEL));
            } catch (IOException | RuntimeException exception) {
                // vanilla's NBT reader throws various unchecked exceptions for a damaged tag
                countUnreadable();
                Palettized.LOG.warn("pass.chunk.unreadable file={} chunk={}", regionFile, chunk, exception);
                return null;
            }
            // outside the try block, because a failed converter must fail the whole file
            runConverters(converters, chunkX + chunk % CHUNKS_PER_SIDE, chunkZ + chunk / CHUNKS_PER_SIDE, chunkTag);
            return ChunkRecords.split(chunkTag, managers);
        }

        static void runConverters(List<IChunkConverter> converters, int chunkX, int chunkZ, NBTTagCompound chunkTag)
            throws IOException {
            for (IChunkConverter converter : converters) {
                converter.convertChunk(chunkX, chunkZ, chunkTag);
            }
            fillMissingTerrain(chunkTag);
        }

        private void countUnreadable() {
            tally.unreadableChunks.increment();
            tally.filesWithUnreadableChunks.add(regionFile);
        }

        /** Returns null for a chunk without a location or with a damaged one. Vanilla doesn't read those either. */
        @Nullable
        private byte[] readSectors(FileChannel source, int chunk) throws IOException {
            int location = locations[chunk];
            if (location == 0) {
                return null;
            }
            int firstSector = location >>> SECTOR_COUNT_BITS;
            long start = (long) firstSector * SECTOR_BYTES;
            long sectorBytes = countSectors(source, location, start) * SECTOR_BYTES;
            if (firstSector < HEADER_SECTORS || sectorBytes == 0 || start >= source.size()) {
                countUnreadable();
                Palettized.LOG.warn("pass.location.damaged file={} chunk={} location={}", regionFile, chunk, location);
                return null;
            }
            // the last record can end before its last sector does
            return readFully(source, start, (int) Math.min(sectorBytes, source.size() - start)).array();
        }

        // for the count 255, Hodgepodge's RegionFile computes the real count from the record's length
        private static long countSectors(FileChannel source, int location, long start) throws IOException {
            int sectorCount = location & SECTOR_COUNT_MASK;
            if (sectorCount < MAX_RECORD_SECTORS || start + Integer.BYTES > source.size()) {
                return sectorCount;
            }
            int length = readFully(source, start, Integer.BYTES).getInt();
            return length > 0 ? ((long) length + Integer.BYTES) / SECTOR_BYTES + 1 : sectorCount;
        }

        private static NBTTagCompound readChunkTag(byte[] sectors) throws IOException {
            final int DATA_START = Integer.BYTES + 1;
            int length = sectors.length < DATA_START ? 0
                : ByteBuffer.wrap(sectors)
                    .getInt();
            if (length <= 0 || length > sectors.length - Integer.BYTES) {
                throw new IOException(
                    "Record length " + length
                        + " in "
                        + sectors.length
                        + " bytes of sectors (expected 1 to "
                        + (sectors.length - Integer.BYTES)
                        + ")");
            }
            InputStream data = new ByteArrayInputStream(sectors, DATA_START, length - 1);
            byte compression = sectors[Integer.BYTES];
            InputStream decompressed;
            if (compression == GZIP) {
                decompressed = new GZIPInputStream(data);
            } else if (compression == ZLIB) {
                decompressed = new InflaterInputStream(data);
            } else {
                throw new IOException("Compression type " + compression + " (expected 1 or 2)");
            }
            // vanilla's NBT reader builds a crash report for a damaged stream. Decompress first to get an IOException
            byte[] nbt;
            try (InputStream in = decompressed) {
                nbt = ByteStreams.toByteArray(in);
            }
            NBTTagCompound chunkTag = CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(nbt)));
            if (!chunkTag.getCompoundTag(ChunkRecords.LEVEL)
                .hasKey(ChunkRecords.SECTION_LIST, Constants.NBT.TAG_LIST)) {
                throw new IOException("Chunk without a section list (expected Level.Sections)");
            }
            return chunkTag;
        }

        /** Replaces the block and light tags of each section with {@link TerrainFormat#TAG}. */
        private static void convertTerrain(NBTTagCompound chunkTag) throws IOException {
            NBTTagList sections = getSections(chunkTag);
            for (int i = 0; i < sections.tagCount(); i++) {
                NBTTagCompound section = sections.getCompoundTagAt(i);
                ChunkRecords.readSectionY(section);
                byte[] terrain = TerrainFormat.readSectionTag(section);
                TerrainFormat.removeTags(section);
                section.setByteArray(TerrainFormat.TAG, terrain);
            }
        }

        private static NBTTagList getSections(NBTTagCompound chunkTag) {
            return chunkTag.getCompoundTag(ChunkRecords.LEVEL)
                .getTagList(ChunkRecords.SECTION_LIST, Constants.NBT.TAG_COMPOUND);
        }

        // `ChunkRecords.split()` reads a section without the tag as air without light. Use air in full skylight
        private static void fillMissingTerrain(NBTTagCompound chunkTag) {
            NBTTagList sections = getSections(chunkTag);
            for (int i = 0; i < sections.tagCount(); i++) {
                NBTTagCompound section = sections.getCompoundTagAt(i);
                if (!TerrainFormat.hasTerrain(section)) {
                    section.setByteArray(TerrainFormat.TAG, TerrainFormat.getEmpty());
                }
            }
        }

        private void checkFiles() throws IOException {
            try (PalettizedFile region = PalettizedFile.open(columns.written, false, managers);
                PalettizedFile zone = PalettizedFile.open(sections.written, true, managers)) {
                for (int chunk = 0; chunk < CHUNKS; chunk++) {
                    if (records[chunk] == 0) {
                        continue;
                    }
                    int x = chunk % CHUNKS_PER_SIDE;
                    int z = chunk / CHUNKS_PER_SIDE;
                    List<StoredRecord> read = new ArrayList<>(region.read(x, z));
                    read.addAll(zone.read(x, z));
                    if (read.size() != records[chunk]) {
                        throw new IOException(
                            "Chunk " + chunk
                                + " of "
                                + columns.path
                                + " has "
                                + read.size()
                                + " records (expected "
                                + records[chunk]
                                + ")");
                    }
                    for (StoredRecord record : read) {
                        record.decompress();
                    }
                }
            }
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

        /** A new file is written under a temporary name until it is checked. */
        private static final class Target {

            final Path path;
            final Path written;
            private final boolean exists;

            Target(Path path) {
                this.path = path;
                this.exists = Files.exists(path);
                this.written = exists ? path : path.resolveSibling(path.getFileName() + ".tmp");
            }

            void prepare() throws IOException {
                if (!exists) {
                    Files.deleteIfExists(written);
                }
            }

            void finish(boolean isKept) throws IOException {
                if (exists) {
                    return;
                }
                if (isKept) {
                    Files.move(written, path, StandardCopyOption.ATOMIC_MOVE);
                } else {
                    Files.deleteIfExists(written);
                }
            }
        }
    }

    private static final class Tally {

        final AtomicInteger doneFiles = new AtomicInteger();
        final AtomicInteger failedFiles = new AtomicInteger();
        final LongAdder convertedChunks = new LongAdder();
        final LongAdder unreadableChunks = new LongAdder();
        final Set<Path> filesWithUnreadableChunks = ConcurrentHashMap.newKeySet();
        // by folder
        final Map<Path, AtomicInteger> unconvertedFiles = new HashMap<>();

        PassResult toResult(int regionFiles) {
            return new PassResult(regionFiles, convertedChunks.sum(), unreadableChunks.sum(), failedFiles.get());
        }
    }
}
