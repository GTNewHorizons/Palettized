package com.gtnewhorizons.palettized.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.storage.RegionFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnewhorizons.palettized.section.PalettizedFormat;
import com.gtnewhorizons.palettized.section.TestSections;

/** Checks that {@link WorldConversion} rewrites the chunks of each dimension's region folder, and only those. */
class WorldConversionTest {

    private static final long SEED = 3;
    // three corners of a region of 32 by 32 chunks, and one chunk inside the region
    private static final int[][] CHUNK_POSITIONS = { { 0, 0 }, { 31, 31 }, { 0, 31 }, { 17, 5 } };

    /**
     * A pass converts every section of every region folder, and a second pass rewrites nothing. A region file outside a
     * folder named region is left alone.
     */
    @Test
    void passConvertsEveryRegionFolder(@TempDir Path saveDirectory) throws IOException {
        List<Path> regionFiles = Arrays.asList(
            saveDirectory.resolve("region/r.0.0.mca"),
            saveDirectory.resolve("DIM-1/region/r.-1.2.mca"),
            saveDirectory.resolve("DIM-112/region/r.3.-4.mca"));
        Path otherFile = saveDirectory.resolve("backups/r.0.0.mca");
        List<NBTTagCompound> originals = new ArrayList<>();
        int seed = 0;
        for (Path regionFile : regionFiles) {
            originals.addAll(writeChunks(regionFile, seed++));
        }
        List<NBTTagCompound> otherOriginals = writeChunks(otherFile, seed);

        WorldConversion.PassResult conversion = WorldConversion.convert(saveDirectory);
        WorldConversion.PassResult repeat = WorldConversion.convert(saveDirectory);

        assertTrue(conversion.isComplete());
        assertEquals(regionFiles.size(), conversion.regionFiles());
        assertEquals(originals.size(), conversion.rewrittenChunks());
        assertEquals(0, repeat.rewrittenChunks());
        List<NBTTagCompound> expected = new ArrayList<>();
        for (NBTTagCompound chunkTag : originals) {
            expected.add(convertSections(chunkTag));
        }
        assertEquals(expected, readAllChunks(regionFiles));
        assertEquals(otherOriginals, readAllChunks(Arrays.asList(otherFile)));
    }

    private static List<NBTTagCompound> writeChunks(Path regionFile, int seed) throws IOException {
        final int SECTIONS = 2;
        final int DISTINCT_VALUES = 17;
        Files.createDirectories(regionFile.getParent());
        RegionFile region = new RegionFile(regionFile.toFile());
        List<NBTTagCompound> chunkTags = new ArrayList<>();
        try {
            for (int[] position : CHUNK_POSITIONS) {
                NBTTagList sections = new NBTTagList();
                for (int y = 0; y < SECTIONS; y++) {
                    long sectionSeed = SEED + seed * 100L + position[0] * 10L + y;
                    sections.appendTag(
                        TestSections.createEndlessIdsSection(
                            y,
                            TestSections.generateValues(sectionSeed, DISTINCT_VALUES, TestSections.MAX_BLOCK_ID),
                            TestSections.generateValues(sectionSeed, DISTINCT_VALUES, TestSections.MAX_METADATA)));
                }
                NBTTagCompound level = new NBTTagCompound();
                level.setInteger("xPos", position[0]);
                level.setInteger("zPos", position[1]);
                level.setTag("Sections", sections);
                NBTTagCompound chunkTag = new NBTTagCompound();
                chunkTag.setTag("Level", level);
                try (DataOutputStream out = region.getChunkDataOutputStream(position[0], position[1])) {
                    CompressedStreamTools.write(chunkTag, out);
                }
                chunkTags.add(chunkTag);
            }
        } finally {
            region.close();
        }
        return chunkTags;
    }

    private static List<NBTTagCompound> readAllChunks(List<Path> regionFiles) throws IOException {
        List<NBTTagCompound> chunkTags = new ArrayList<>();
        for (Path regionFile : regionFiles) {
            RegionFile region = new RegionFile(regionFile.toFile());
            try {
                for (int[] position : CHUNK_POSITIONS) {
                    try (DataInputStream in = region.getChunkDataInputStream(position[0], position[1])) {
                        chunkTags.add(CompressedStreamTools.read(in));
                    }
                }
            } finally {
                region.close();
            }
        }
        return chunkTags;
    }

    private static NBTTagCompound convertSections(NBTTagCompound chunkTag) {
        final int COMPOUND_TYPE = 10;
        NBTTagCompound converted = (NBTTagCompound) chunkTag.copy();
        NBTTagList sections = converted.getCompoundTag("Level")
            .getTagList("Sections", COMPOUND_TYPE);
        for (int i = 0; i < sections.tagCount(); i++) {
            PalettizedFormat.convertEndlessIdsNbt(sections.getCompoundTagAt(i));
        }
        return converted;
    }
}
