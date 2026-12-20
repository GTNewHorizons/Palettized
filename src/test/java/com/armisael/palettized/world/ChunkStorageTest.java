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

import net.minecraft.nbt.NBTTagCompound;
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

    /** After a read that fails, the game generates the chunk again and saves the new chunk. */
    @Test
    void generatedChunkDoesNotReplaceAnUnreadableChunk() throws IOException {
        final int VERSION_OFFSET = 7;
        ChunkStorage.of(folder.toFile())
            .writeChunk(0, 0, createChunk("original"));
        ChunkStorage.closeAll();
        Path file = folder.resolve("region/r.0.0.palettized");
        byte[] original = Files.readAllBytes(file);
        byte[] unreadable = original.clone();
        unreadable[VERSION_OFFSET]++;
        Files.write(file, unreadable);

        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        assertFalse(storage.canLoadChunk(0, 0));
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
    }

    /** The game saves an unchanged chunk only once, so a save that fails is written when the file is free again. */
    @Test
    void failedSaveIsWrittenLater() throws IOException {
        Path file = folder.resolve("region/r.0.0.palettized");
        Files.createDirectories(file);
        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        storage.writeChunk(0, 0, createChunk("first"));
        storage.writeChunk(0, 0, createChunk("second"));
        assertEquals("second", readContent(storage.loadChunk(0, 0)));
        Files.delete(file);

        ChunkStorage.closeAll();

        assertEquals("second", readContent(storage.loadChunk(0, 0)));
        assertTrue(Files.isRegularFile(file));
    }

    /** A mod that saves by section can save sections above vanilla's height. */
    @Test
    void chunkSaveKeepsASectionAboveItsHeight() throws IOException {
        final int SECTION_Y = 20;
        ChunkStorage storage = ChunkStorage.of(folder.toFile());
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setInteger("population", 3);
        storage.writeColumn(0, 0, createChunk("column"));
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
