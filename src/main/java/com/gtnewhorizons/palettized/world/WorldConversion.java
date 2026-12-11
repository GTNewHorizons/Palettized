package com.gtnewhorizons.palettized.world;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.storage.RegionFile;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.section.PalettizedFormat;

/**
 * Rewrites the sections of every region file of a save from EndlessIDs' format into palettes. Each thread converts one
 * region file at a time. The pass reads each rewritten chunk back, and counts a chunk that doesn't read back with
 * palettes in every section as failed.
 */
public final class WorldConversion {

    // the loading screen reads the pass that runs now from the client thread. A pass runs while the server loads a
    // world, so one pass runs at a time
    @Nullable
    private static volatile RunningPass runningPass;

    private WorldConversion() {}

    public static PassResult convert(Path saveDirectory) {
        List<Path> regionFiles;
        try {
            regionFiles = findRegionFiles(saveDirectory);
        } catch (IOException | UncheckedIOException exception) {
            Palettized.LOG.error("pass.unreadable directory={}", saveDirectory, exception);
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
        Palettized.LOG.info(
            "pass.done regionFiles={} rewrittenChunks={} failedChunks={} unreadableChunks={} failedFiles={} seconds={}",
            result.regionFiles(),
            result.rewrittenChunks(),
            result.failedChunks(),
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
            tasks.add(pool.submit(() -> convertRegionFile(regionFile, tally)));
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

    private static void convertRegionFile(Path regionFile, Tally tally) {
        RegionConversion conversion = new RegionConversion(regionFile, tally);
        try {
            conversion.run();
        } finally {
            conversion.close();
            tally.doneFiles.incrementAndGet();
        }
    }

    @Desugar
    public record PassResult(int regionFiles, long rewrittenChunks, long failedChunks, long unreadableChunks,
        int failedFiles) {

        public boolean isComplete() {
            return failedChunks == 0 && failedFiles == 0;
        }
    }

    @Desugar
    public record PassProgress(int doneFiles, int regionFiles, long rewrittenChunks, long seconds) {

        public int getPercent() {
            final int ALL = 100;
            return regionFiles == 0 ? ALL : ALL * doneFiles / regionFiles;
        }
    }

    @Desugar
    private record RunningPass(Tally tally, int regionFiles, long startNanos) {}

    private static final class RegionConversion {

        private final Path regionFile;
        private final Tally tally;
        private final RegionFile region;

        RegionConversion(Path regionFile, Tally tally) {
            this.regionFile = regionFile;
            this.tally = tally;
            region = new RegionFile(regionFile.toFile());
        }

        void run() {
            final int CHUNKS_PER_SIDE = 32;
            for (int z = 0; z < CHUNKS_PER_SIDE; z++) {
                for (int x = 0; x < CHUNKS_PER_SIDE; x++) {
                    if (region.isChunkSaved(x, z)) {
                        convertChunk(x, z);
                    }
                }
            }
        }

        private void convertChunk(int x, int z) {
            NBTTagCompound chunkTag;
            try {
                chunkTag = readChunk(x, z);
            } catch (IOException exception) {
                // the game generates a chunk again when the game can't read the chunk. The format doesn't change that,
                // so skip the chunk
                tally.unreadableChunks.increment();
                Palettized.LOG.warn("pass.chunk.unreadable file={} x={} z={}", regionFile, x, z, exception);
                return;
            }
            if (chunkTag == null || convertSections(chunkTag) == 0) {
                return;
            }
            try {
                writeChunk(chunkTag, x, z);
            } catch (IOException exception) {
                tally.failedChunks.increment();
                Palettized.LOG.error("pass.chunk.failed file={} x={} z={}", regionFile, x, z, exception);
                return;
            }
            tally.rewrittenChunks.increment();
        }

        @Nullable
        private NBTTagCompound readChunk(int x, int z) throws IOException {
            DataInputStream in = region.getChunkDataInputStream(x, z);
            if (in == null) {
                return null;
            }
            try (DataInputStream chunkIn = in) {
                return CompressedStreamTools.read(chunkIn);
            }
        }

        private static int convertSections(NBTTagCompound chunkTag) {
            NBTTagList sections = readSections(chunkTag);
            int converted = 0;
            for (int i = 0; i < sections.tagCount(); i++) {
                NBTTagCompound sectionTag = sections.getCompoundTagAt(i);
                if (!PalettizedFormat.hasPalettes(sectionTag)) {
                    PalettizedFormat.convertEndlessIdsNbt(sectionTag);
                    converted++;
                }
            }
            return converted;
        }

        /** @throws IOException if a section of the chunk reads back without palettes */
        private void writeChunk(NBTTagCompound chunkTag, int x, int z) throws IOException {
            try (DataOutputStream out = region.getChunkDataOutputStream(x, z)) {
                CompressedStreamTools.write(chunkTag, out);
            }
            // RegionFile.write() prints the stack trace of an I/O error without a throw, and skips a chunk of 1 MiB or
            // more. Read the chunk back
            NBTTagCompound writtenTag = readChunk(x, z);
            if (writtenTag == null || !hasPalettes(writtenTag)) {
                throw new IOException(
                    "Chunk " + x + ", " + z + " of " + regionFile + " reads back without palettes in every section");
            }
        }

        private static boolean hasPalettes(NBTTagCompound chunkTag) {
            NBTTagList sections = readSections(chunkTag);
            for (int i = 0; i < sections.tagCount(); i++) {
                if (!PalettizedFormat.hasPalettes(sections.getCompoundTagAt(i))) {
                    return false;
                }
            }
            return true;
        }

        private static NBTTagList readSections(NBTTagCompound chunkTag) {
            final int COMPOUND_TYPE = 10;
            return chunkTag.getCompoundTag("Level")
                .getTagList("Sections", COMPOUND_TYPE);
        }

        void close() {
            try {
                region.close();
            } catch (IOException exception) {
                tally.failedFiles.incrementAndGet();
                Palettized.LOG.error("pass.file.failed file={}", regionFile, exception);
            }
        }
    }

    private static final class Tally {

        final AtomicInteger doneFiles = new AtomicInteger();
        final AtomicInteger failedFiles = new AtomicInteger();
        final LongAdder rewrittenChunks = new LongAdder();
        final LongAdder failedChunks = new LongAdder();
        final LongAdder unreadableChunks = new LongAdder();

        PassResult toResult(int regionFiles) {
            return new PassResult(
                regionFiles,
                rewrittenChunks.sum(),
                failedChunks.sum(),
                unreadableChunks.sum(),
                failedFiles.get());
        }
    }
}
