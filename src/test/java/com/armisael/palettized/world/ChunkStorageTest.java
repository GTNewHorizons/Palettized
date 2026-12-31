package com.armisael.palettized.world;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.common.util.Constants;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks that {@link ChunkStorage} doesn't replace a chunk that it couldn't read. */
class ChunkStorageTest {

    @TempDir
    Path folder;

    @AfterEach
    void closeFiles() {
        ChunkStorage.closeAll();
    }

    /**
     * After a read that fails, the game generates the chunk again and saves the new chunk. A chunk that isn't in the
     * file is saved once the file can be read.
     */
    @Test
    void generatedChunkDoesNotReplaceAnUnreadableChunk() throws IOException {
        final int VERSION_OFFSET = 7;
        ChunkStorage.of(folder.toFile())
            .writeChunk(0, 0, createChunk("original"));
        ChunkStorage.of(folder.toFile())
            .writeChunk(2, 0, createChunk("original"));
        ChunkStorage.closeAll();
        Path file = folder.resolve("region/r.0.0.palettized");
        byte[] original = Files.readAllBytes(file);
        byte[] unreadable = original.clone();
        unreadable[VERSION_OFFSET]++;
        Files.write(file, unreadable);

        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        assertFalse(storage.canLoadChunk(0, 0));
        assertFalse(storage.canLoadChunk(1, 0));
        assertTrue(storage.canFileHaveChunk(2, 0));
        assertThrows(IOException.class, () -> storage.loadChunk(0, 0));
        // another program had the file open, and closed it
        Files.write(file, original);
        // a read of another mod doesn't make the generated chunk the saved one
        assertNotNull(storage.readChunk(0, 0));
        storage.writeChunk(0, 0, createChunk("generated"));
        assertArrayEquals(original, Files.readAllBytes(file));

        assertNotNull(storage.loadChunk(0, 0));
        storage.writeChunk(0, 0, createChunk("changed"));
        assertFalse(Arrays.equals(original, Files.readAllBytes(file)));

        // a failed read of another mod doesn't keep a loaded chunk from being saved
        storage.writeChunk(2, 0, createChunk("changed"));
        assertEquals("changed", readContent(storage.loadChunk(2, 0)));

        storage.writeChunk(1, 0, createChunk("new"));
        assertEquals("new", readContent(storage.loadChunk(1, 0)));
    }

    @Test
    void failedSaveIsWrittenLater() throws IOException {
        Path file = folder.resolve("region/r.0.0.palettized");
        Files.createDirectories(file);
        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        storage.writeChunk(0, 0, createChunk("first"));
        NBTTagCompound saved = createChunk("second");
        storage.writeChunk(0, 0, saved);
        // a change to the saved or the loaded NBT doesn't reach the waiting save
        saved.getCompoundTag("Level")
            .setString("content", "changed");
        NBTTagCompound loaded = storage.loadChunk(0, 0);
        assertEquals("second", readContent(loaded));
        loaded.getCompoundTag("Level")
            .setString("content", "changed");
        Files.delete(file);

        ChunkStorage.closeAll();

        assertEquals("second", readContent(storage.loadChunk(0, 0)));
        assertTrue(Files.isRegularFile(file));

        // stands in for a tag that the game removes during a write
        NBTTagCompound changing = createChunk("third");
        NBTTagCompound changingLevel = changing.getCompoundTag("Level");
        changingLevel.setTag("removed", null);
        assertThrows(NullPointerException.class, () -> storage.writeChunk(0, 0, changing));
        assertEquals("second", readContent(storage.loadChunk(0, 0)));
        changingLevel.removeTag("removed");
        ChunkStorage.closeAll();
        assertEquals("third", readContent(storage.loadChunk(0, 0)));
    }

    /**
     * A damaged record loads as missing, and a save of the same data replaces it. A chunk with a damaged column doesn't
     * load, and the next save replaces the chunk. Copies of the files keep the records.
     */
    @Test
    void damagedRecordStaysInACopy() throws IOException {
        // the header of the file, of the batch, and of the record
        final int FRAME_OFFSET = 8 + 16 + 21;
        NBTTagList entities = new NBTTagList();
        entities.appendTag(createChunk("entity"));
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setTag("Entities", entities);
        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        storage.writeSection(0, 0, 0, sectionTag);
        ChunkStorage.closeAll();
        Path file = folder.resolve("region/z.0.0.0.palettized");
        byte[] damaged = Files.readAllBytes(file);
        damaged[FRAME_OFFSET]++;
        Files.write(file, damaged);

        assertFalse(
            storage.readSection(0, 0, 0)
                .hasKey("Entities"));
        storage.writeSection(0, 0, 0, sectionTag);

        assertEquals(sectionTag, storage.readSection(0, 0, 0));
        assertArrayEquals(damaged, Files.readAllBytes(folder.resolve("region/z.0.0.0.palettized.damaged")));

        final int NEXT_REGION_CHUNK_X = 32;
        storage.writeChunk(NEXT_REGION_CHUNK_X, 0, createChunk("original"));
        storage.writeSection(NEXT_REGION_CHUNK_X, 0, 0, sectionTag);
        ChunkStorage.closeAll();
        Path columnFile = folder.resolve("region/r.1.0.palettized");
        byte[] damagedColumn = Files.readAllBytes(columnFile);
        damagedColumn[FRAME_OFFSET]++;
        Files.write(columnFile, damagedColumn);
        byte[] sections = Files.readAllBytes(folder.resolve("region/z.1.0.0.palettized"));

        assertThrows(IOException.class, () -> storage.loadChunk(NEXT_REGION_CHUNK_X, 0));
        storage.writeChunk(NEXT_REGION_CHUNK_X, 0, createChunk("generated"));

        assertEquals("generated", readContent(storage.loadChunk(NEXT_REGION_CHUNK_X, 0)));
        assertArrayEquals(damagedColumn, Files.readAllBytes(folder.resolve("region/r.1.0.palettized.damaged")));
        assertArrayEquals(sections, Files.readAllBytes(folder.resolve("region/z.1.0.0.palettized.damaged")));
    }

    /** A file that can't be written doesn't stop the saves in the other files. */
    @Test
    void failedFileDoesNotStopTheOtherFiles() throws IOException {
        final int CHUNKS_PER_SIDE = 32;
        Files.createDirectories(folder.resolve("region/r.0.0.palettized"));
        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        Map<ChunkCoordIntPair, NBTTagCompound> columns = new LinkedHashMap<>();
        for (int region = -1; region <= 1; region++) {
            columns.put(new ChunkCoordIntPair(region * CHUNKS_PER_SIDE, 0), createChunk("column"));
        }

        assertThrows(IOException.class, () -> storage.writeColumns(columns));

        assertEquals("column", readContent(storage.readColumn(-CHUNKS_PER_SIDE, 0)));
        assertEquals("column", readContent(storage.readColumn(CHUNKS_PER_SIDE, 0)));
    }

    /**
     * A mod that saves by section can save sections above vanilla's height. A save of the chunk replaces only the
     * sections below.
     */
    @Test
    void chunkSaveKeepsASectionAboveItsHeight() throws IOException {
        final int SECTION_Y = 20;
        final int HIGHEST_SECTION = 15;
        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        NBTTagList entities = new NBTTagList();
        entities.appendTag(createChunk("entity"));
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setInteger("population", 3);
        sectionTag.setTag("Entities", entities);
        storage.writeColumn(0, 0, createChunk("column"));
        storage.writeSection(0, HIGHEST_SECTION, 0, sectionTag);
        storage.writeSection(0, SECTION_Y, 0, sectionTag);
        assertEquals("column", readContent(storage.readColumn(0, 0)));

        storage.writeChunk(0, 0, createChunk("chunk"));

        assertEquals(sectionTag, storage.readSection(0, SECTION_Y, 0));
        assertEquals(Collections.singletonList(new ChunkPosition(0, SECTION_Y, 0)), storage.listSections());
        NBTTagCompound chunkTag = storage.loadChunk(0, 0);
        assertEquals("chunk", readContent(chunkTag));
        assertEquals(
            0,
            chunkTag.getCompoundTag("Level")
                .getTagList("Sections", Constants.NBT.TAG_COMPOUND)
                .tagCount());
    }

    private static String readContent(NBTTagCompound chunkTag) {
        return chunkTag.getCompoundTag("Level")
            .getString("content");
    }

    private static NBTTagCompound createChunk(String content) {
        NBTTagCompound level = new NBTTagCompound();
        level.setString("content", content);
        NBTTagCompound chunkTag = new NBTTagCompound();
        chunkTag.setTag("Level", level);
        return chunkTag;
    }
}
