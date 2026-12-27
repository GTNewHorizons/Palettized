package com.armisael.palettized.world;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;

import org.junit.jupiter.api.Test;

import com.armisael.palettized.section.IPalettizedSection;
import com.armisael.palettized.section.TerrainFormat;
import com.armisael.palettized.section.TestSections;
import com.armisael.palettized.worldformat.RecordKey;

/** Checks that {@link ChunkRecords} splits a chunk into the records of the format, and merges the same chunk. */
class ChunkRecordsTest {

    private static final int CHUNK_X = -3;
    private static final int CHUNK_Z = 40;
    private static final Set<String> MANAGERS = new HashSet<>(
        Arrays.asList("mod:column", "mod:section", "vanilla:none"));

    @Test
    void mergedChunkEqualsTheSplitChunk() throws IOException {
        NBTTagCompound chunkTag = createChunk();
        NBTTagCompound original = (NBTTagCompound) chunkTag.copy();

        Map<RecordKey, byte[]> payloads = ChunkRecords.split(chunkTag, MANAGERS);

        // a load can read the NBT at the same time
        assertEquals(original, chunkTag);
        assertEquals(original, ChunkRecords.merge(CHUNK_X, CHUNK_Z, payloads));
        assertEquals(
            new HashSet<>(
                Arrays.asList(
                    RecordKey.COLUMN,
                    RecordKey.createTerrain(0),
                    RecordKey.createTerrain(4),
                    RecordKey.createContents(0),
                    RecordKey.createContents(4),
                    RecordKey.createContents(15),
                    RecordKey.createSectionTags(4),
                    RecordKey.createManagerData("mod:column", RecordKey.WHOLE_COLUMN),
                    RecordKey.createManagerData("mod:section", 4))),
            payloads.keySet());
    }

    /** A change of a tile entity changes only the contents record of its section. */
    @Test
    void tileEntityChangesOnlyItsContents() throws IOException {
        NBTTagCompound chunkTag = createChunk();
        Map<RecordKey, byte[]> before = ChunkRecords.split(chunkTag, MANAGERS);
        NBTTagCompound level = chunkTag.getCompoundTag("Level");
        // the game writes both at each save
        level.setLong("LastUpdate", 12345);
        level.setByte("V", (byte) 1);
        level.getTagList("TileEntities", Constants.NBT.TAG_COMPOUND)
            .getCompoundTagAt(0)
            .setInteger("energy", 7);

        Map<RecordKey, byte[]> after = ChunkRecords.split(chunkTag, MANAGERS);

        Set<RecordKey> changed = new HashSet<>();
        for (Map.Entry<RecordKey, byte[]> payload : after.entrySet()) {
            if (!Arrays.equals(payload.getValue(), before.get(payload.getKey()))) {
                changed.add(payload.getKey());
            }
        }
        assertEquals(new HashSet<>(Arrays.asList(RecordKey.createContents(0))), changed);
    }

    /** A section that is saved with its chunk reads the same as one that is saved on its own. */
    @Test
    void sectionOfAChunkEqualsTheSectionSavedAlone() throws IOException {
        NBTTagCompound chunkTag = createChunk();
        NBTTagCompound level = chunkTag.getCompoundTag("Level");
        NBTTagCompound sectionTag = (NBTTagCompound) level.getTagList("Sections", Constants.NBT.TAG_COMPOUND)
            .getCompoundTagAt(1)
            .copy();
        sectionTag.removeTag("Y");
        NBTTagList tileEntities = new NBTTagList();
        tileEntities.appendTag(createBlockTag(64));
        tileEntities.appendTag(createBlockTag(79));
        sectionTag.setTag("TileEntities", tileEntities);
        sectionTag.setTag("TileTicks", level.getTag("TileTicks"));
        NBTTagCompound original = (NBTTagCompound) sectionTag.copy();

        Map<RecordKey, byte[]> payloads = ChunkRecords.splitSection(4, sectionTag, MANAGERS);

        assertEquals(original, sectionTag);
        assertEquals(original, ChunkRecords.mergeSection(4, payloads));
        assertEquals(original, ChunkRecords.mergeSection(4, ChunkRecords.split(chunkTag, MANAGERS)));
        assertEquals(
            new HashSet<>(
                Arrays.asList(
                    RecordKey.createTerrain(4),
                    RecordKey.createContents(4),
                    RecordKey.createSectionTags(4),
                    RecordKey.createManagerData("mod:section", 4))),
            payloads.keySet());
    }

    /** A section of air in full skylight reads as a missing section, unless it has other data. */
    @Test
    void emptySectionIsNotSaved() throws IOException {
        NBTTagCompound chunkTag = createChunk();
        NBTTagCompound empty = new NBTTagCompound();
        empty.setByte("Y", (byte) 9);
        empty.setByteArray(TerrainFormat.TAG, TerrainFormat.getEmpty());
        chunkTag.getCompoundTag("Level")
            .getTagList("Sections", Constants.NBT.TAG_COMPOUND)
            .appendTag(empty);
        assertFalse(
            ChunkRecords.split(chunkTag, MANAGERS)
                .containsKey(RecordKey.createTerrain(9)));

        NBTTagCompound data = new NBTTagCompound();
        data.setInteger("value", 1);
        NBTTagCompound domain = new NBTTagCompound();
        domain.setTag("section", data);
        empty.setTag("mod", domain);
        NBTTagCompound merged = ChunkRecords.merge(CHUNK_X, CHUNK_Z, ChunkRecords.split(chunkTag, MANAGERS));
        NBTTagCompound read = merged.getCompoundTag("Level")
            .getTagList("Sections", Constants.NBT.TAG_COMPOUND)
            .getCompoundTagAt(2);
        assertEquals(empty, read);
        assertArrayEquals(new int[IPalettizedSection.SIZE], TerrainFormat.readBlockIds(read));
    }

    private static NBTTagCompound createChunk() {
        NBTTagCompound level = new NBTTagCompound();
        level.setInteger("xPos", CHUNK_X);
        level.setInteger("zPos", CHUNK_Z);
        level.setBoolean("TerrainPopulated", true);
        level.setIntArray("HeightMap", new int[256]);
        NBTTagList sections = new NBTTagList();
        sections.appendTag(createSection(0));
        NBTTagCompound section = createSection(4);
        NBTTagCompound sectionDomain = createManagerDomain("section");
        // a region file from before the removal of a manager has the manager's data
        sectionDomain.setTag("removed", createManagerDomain("data"));
        section.setTag("mod", sectionDomain);
        // a privileged manager writes into the section tag itself
        section.setByteArray("PrivilegedData", new byte[] { 1, 2 });
        sections.appendTag(section);
        level.setTag("Sections", sections);

        NBTTagCompound domain = createManagerDomain("column");
        // ChunkAPI gives a manager without data an empty compound, and leaves the compound of a removed manager out
        domain.setTag("notInstalled", new NBTTagCompound());
        level.setTag("mod", domain);

        NBTTagList entities = new NBTTagList();
        entities.appendTag(createEntity(3.5));
        entities.appendTag(createEntity(300));
        level.setTag("Entities", entities);
        NBTTagList tileEntities = new NBTTagList();
        tileEntities.appendTag(createBlockTag(2));
        tileEntities.appendTag(createBlockTag(64));
        tileEntities.appendTag(createBlockTag(79));
        level.setTag("TileEntities", tileEntities);
        NBTTagList ticks = new NBTTagList();
        ticks.appendTag(createBlockTag(65));
        level.setTag("TileTicks", ticks);

        NBTTagCompound chunkTag = new NBTTagCompound();
        chunkTag.setTag("Level", level);
        // a `ChunkDataEvent.Save` handler writes beside the level tag
        chunkTag.setString("eventData", "value");
        return chunkTag;
    }

    private static NBTTagCompound createSection(int y) {
        final int DISTINCT_VALUES = 20;
        int[] blockIds = TestSections.generateValues(y, DISTINCT_VALUES, TestSections.MAX_BLOCK_ID);
        NBTTagCompound endlessIds = TestSections
            .createEndlessIdsSection(y, blockIds, TestSections.deriveMetadata(blockIds));
        NBTTagCompound section = new NBTTagCompound();
        section.setByte("Y", (byte) y);
        section.setByteArray(TerrainFormat.TAG, TerrainFormat.readSectionTag(endlessIds));
        return section;
    }

    private static NBTTagCompound createManagerDomain(String id) {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("id", id);
        NBTTagCompound domain = new NBTTagCompound();
        domain.setTag(id, data);
        return domain;
    }

    private static NBTTagCompound createEntity(double y) {
        NBTTagList position = new NBTTagList();
        for (double coordinate : new double[] { 1, y, 2 }) {
            position.appendTag(new NBTTagDouble(coordinate));
        }
        NBTTagCompound entity = new NBTTagCompound();
        entity.setTag("Pos", position);
        return entity;
    }

    private static NBTTagCompound createBlockTag(int y) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("y", y);
        return tag;
    }
}
