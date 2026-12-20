package com.armisael.palettized.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.MathHelper;
import net.minecraftforge.common.util.Constants;

import com.armisael.palettized.section.TerrainFormat;
import com.armisael.palettized.worldformat.RecordKey;
import com.armisael.palettized.worldformat.RecordType;
import com.github.bsideup.jabel.Desugar;

/**
 * Splits the NBT of a chunk into records, and merges the records into the NBT. The split only reads the NBT, because a
 * load can read the NBT of a chunk that waits for its save.
 */
final class ChunkRecords {

    static final int SECTIONS = 16;

    static final String LEVEL = "Level";
    static final String SECTION_LIST = "Sections";
    private static final String SECTION_Y = "Y";
    private static final String ENTITIES = "Entities";
    private static final String TILE_ENTITIES = "TileEntities";
    private static final String TILE_TICKS = "TileTicks";
    private static final String[] SECTION_LISTS = { ENTITIES, TILE_ENTITIES, TILE_TICKS };
    private static final String ENTITY_POSITION = "Pos";
    private static final String BLOCK_Y = "y";
    // the tags that privileged ChunkAPI managers write into a section, in the contents record of the section
    private static final String SECTION_TAGS = "Section";
    private static final String X = "xPos";
    private static final String Z = "zPos";
    // the game doesn't read these tags
    private static final String[] UNUSED_TAGS = { "V", "LastUpdate" };

    private ChunkRecords() {}

    /**
     * Returns the payload of each record of the chunk. A record that would be empty isn't in the map.
     *
     * @param managers the names of the installed ChunkAPI managers
     * @throws IOException if a section is outside the world
     */
    static Map<RecordKey, byte[]> split(NBTTagCompound chunkTag, Set<String> managers) throws IOException {
        NBTTagCompound level = chunkTag.getCompoundTag(LEVEL);
        NBTTagCompound[] contents = new NBTTagCompound[SECTIONS];
        for (String list : SECTION_LISTS) {
            splitBySection(level.getTagList(list, Constants.NBT.TAG_COMPOUND), list, contents);
        }
        Map<RecordKey, byte[]> payloads = splitColumn(chunkTag, managers);
        NBTTagList sections = level.getTagList(SECTION_LIST, Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound sectionTag = sections.getCompoundTagAt(i);
            int y = sectionTag.getByte(SECTION_Y);
            if (y < 0 || y >= SECTIONS) {
                throw new IOException("Section at height " + y + " (expected 0 to " + (SECTIONS - 1) + ")");
            }
            addSection(y, sectionTag, true, contents[y], managers, payloads);
            contents[y] = null;
        }
        for (int y = 0; y < SECTIONS; y++) {
            if (contents[y] != null) {
                addSection(y, null, false, contents[y], managers, payloads);
            }
        }
        return payloads;
    }

    /**
     * Returns the payload of each record of the whole column. {@code Level.Sections} and the lists that
     * {@link #splitSection} reads aren't in a record.
     *
     * @param managers the names of the installed ChunkAPI managers
     */
    static Map<RecordKey, byte[]> splitColumn(NBTTagCompound columnTag, Set<String> managers) throws IOException {
        NBTTagCompound column = copyTags(columnTag);
        NBTTagCompound level = copyTags(columnTag.getCompoundTag(LEVEL));
        column.setTag(LEVEL, level);
        for (String list : SECTION_LISTS) {
            level.removeTag(list);
        }
        level.removeTag(SECTION_LIST);
        level.removeTag(X);
        level.removeTag(Z);
        for (String tag : UNUSED_TAGS) {
            level.removeTag(tag);
        }
        Map<RecordKey, byte[]> managerData = new LinkedHashMap<>();
        moveManagerData(level, managers, RecordKey.WHOLE_COLUMN, managerData);

        Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
        payloads.put(RecordKey.COLUMN, writeNbt(column));
        payloads.putAll(managerData);
        return payloads;
    }

    /**
     * Returns the payload of each record of one section. A record that would be empty isn't in the map.
     *
     * @param sectionY   the section's y in its zone
     * @param sectionTag a tag as in {@code Level.Sections}, which can also have the entities, the tile entities and the
     *                   tile ticks of the section as {@code Level} has those of a chunk. The terrain is read from the
     *                   byte array {@link TerrainFormat#TAG}
     */
    static Map<RecordKey, byte[]> splitSection(int sectionY, NBTTagCompound sectionTag, Set<String> managers)
        throws IOException {
        NBTTagCompound tags = copyTags(sectionTag);
        NBTTagCompound contents = null;
        for (String list : SECTION_LISTS) {
            if (tags.getTagList(list, Constants.NBT.TAG_COMPOUND)
                .tagCount() > 0) {
                contents = contents != null ? contents : new NBTTagCompound();
                contents.setTag(list, tags.getTag(list));
            }
            tags.removeTag(list);
        }
        Map<RecordKey, byte[]> payloads = new LinkedHashMap<>();
        addSection(sectionY, tags, TerrainFormat.hasTerrain(tags), contents, managers, payloads);
        return payloads;
    }

    /**
     * @param sectionTag the tags of the section without its lists, or null
     * @param contents   the lists of the section, or null. The other tags of the section are added to the compound
     */
    private static void addSection(int sectionY, @Nullable NBTTagCompound sectionTag, boolean hasTerrain,
        @Nullable NBTTagCompound contents, Set<String> managers, Map<RecordKey, byte[]> payloads) throws IOException {
        if (sectionTag != null) {
            NBTTagCompound tags = copyTags(sectionTag);
            if (hasTerrain) {
                byte[] terrain = TerrainFormat.readSectionTag(tags);
                if (!TerrainFormat.isEmpty(terrain)) {
                    payloads.put(RecordKey.createTerrain(sectionY), terrain);
                }
            }
            TerrainFormat.removeTags(tags);
            tags.removeTag(SECTION_Y);
            moveManagerData(tags, managers, sectionY, payloads);
            if (!tags.hasNoTags()) {
                contents = contents != null ? contents : new NBTTagCompound();
                contents.setTag(SECTION_TAGS, tags);
            }
        }
        if (contents != null) {
            payloads.put(RecordKey.createContents(sectionY), writeNbt(contents));
        }
    }

    /** Returns a compound that has the same tags. A change to the compound doesn't reach {@code tag}. */
    private static NBTTagCompound copyTags(NBTTagCompound tag) {
        NBTTagCompound copy = new NBTTagCompound();
        for (String key : getKeys(tag)) {
            copy.setTag(key, tag.getTag(key));
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Set<String> getKeys(NBTTagCompound tag) {
        return tag.func_150296_c();
    }

    private static void splitBySection(NBTTagList tags, String list, NBTTagCompound[] contents) {
        for (int i = 0; i < tags.tagCount(); i++) {
            NBTTagCompound tag = tags.getCompoundTagAt(i);
            NBTTagCompound section = getOrCreate(contents, findSectionY(tag, list));
            NBTTagList sectionList = section.getTagList(list, Constants.NBT.TAG_COMPOUND);
            sectionList.appendTag(tag);
            section.setTag(list, sectionList);
        }
    }

    // `Chunk.entityLists` has an entity above or below the world in the highest or the lowest section too
    private static int findSectionY(NBTTagCompound tag, String list) {
        final int Y_INDEX = 1;
        final int SECTION_HEIGHT_BITS = 4;
        int y = list.equals(ENTITIES) ? MathHelper.floor_double(
            tag.getTagList(ENTITY_POSITION, Constants.NBT.TAG_DOUBLE)
                .func_150309_d(Y_INDEX))
            : tag.getInteger(BLOCK_Y);
        return MathHelper.clamp_int(y >> SECTION_HEIGHT_BITS, 0, SECTIONS - 1);
    }

    private static NBTTagCompound getOrCreate(NBTTagCompound[] tags, int y) {
        if (tags[y] == null) {
            tags[y] = new NBTTagCompound();
        }
        return tags[y];
    }

    // ChunkAPI gives a manager without privileged access the compound `id` in the compound `domain` of the tag
    private static void moveManagerData(NBTTagCompound tag, Set<String> managers, int sectionY,
        Map<RecordKey, byte[]> payloads) throws IOException {
        for (String manager : managers) {
            ManagerName name = ManagerName.parse(manager);
            if (!tag.hasKey(name.domain(), Constants.NBT.TAG_COMPOUND)) {
                continue;
            }
            NBTTagCompound domain = copyTags(tag.getCompoundTag(name.domain()));
            if (!domain.hasKey(name.id(), Constants.NBT.TAG_COMPOUND)) {
                continue;
            }
            NBTTagCompound data = domain.getCompoundTag(name.id());
            if (!data.hasNoTags()) {
                payloads.put(RecordKey.createManagerData(manager, sectionY), writeNbt(data));
            }
            domain.removeTag(name.id());
            if (domain.hasNoTags()) {
                tag.removeTag(name.domain());
            } else {
                tag.setTag(name.domain(), domain);
            }
        }
    }

    private static byte[] writeNbt(NBTTagCompound tag) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.write(tag, new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    /** Returns the NBT of the chunk from its payloads. The payloads have at least {@link RecordKey#COLUMN}. */
    static NBTTagCompound merge(int chunkX, int chunkZ, Map<RecordKey, byte[]> payloads) throws IOException {
        NBTTagCompound chunkTag = mergeColumn(payloads);
        NBTTagCompound level = chunkTag.getCompoundTag(LEVEL);
        level.setInteger(X, chunkX);
        level.setInteger(Z, chunkZ);
        level.setTag(ENTITIES, new NBTTagList());
        level.setTag(TILE_ENTITIES, new NBTTagList());
        NBTTagList sectionList = new NBTTagList();
        for (int y = 0; y < SECTIONS; y++) {
            NBTTagCompound sectionTag = mergeSection(y, payloads);
            for (String list : SECTION_LISTS) {
                if (sectionTag.hasKey(list, Constants.NBT.TAG_LIST)) {
                    NBTTagList merged = level.getTagList(list, Constants.NBT.TAG_COMPOUND);
                    NBTTagList sectionEntries = sectionTag.getTagList(list, Constants.NBT.TAG_COMPOUND);
                    for (int i = 0; i < sectionEntries.tagCount(); i++) {
                        merged.appendTag(sectionEntries.getCompoundTagAt(i));
                    }
                    level.setTag(list, merged);
                    sectionTag.removeTag(list);
                }
            }
            if (!sectionTag.hasNoTags()) {
                sectionTag.setByte(SECTION_Y, (byte) y);
                if (!TerrainFormat.hasTerrain(sectionTag)) {
                    sectionTag.setByteArray(TerrainFormat.TAG, TerrainFormat.getEmpty());
                }
                sectionList.appendTag(sectionTag);
            }
        }
        level.setTag(SECTION_LIST, sectionList);
        return chunkTag;
    }

    /** Returns the tag that {@link #splitColumn} read. The payloads have at least {@link RecordKey#COLUMN}. */
    static NBTTagCompound mergeColumn(Map<RecordKey, byte[]> payloads) throws IOException {
        NBTTagCompound columnTag = readNbt(payloads.get(RecordKey.COLUMN));
        NBTTagCompound level = columnTag.getCompoundTag(LEVEL);
        columnTag.setTag(LEVEL, level);
        for (Map.Entry<RecordKey, byte[]> payload : payloads.entrySet()) {
            RecordKey key = payload.getKey();
            if (key.type() == RecordType.MANAGER_DATA && key.isWholeColumn()) {
                mergeManagerData(key.manager(), readNbt(payload.getValue()), level);
            }
        }
        return columnTag;
    }

    /**
     * Returns the tag that {@link #splitSection} read, from the payloads of the section at {@code sectionY} in its
     * zone. A section without a terrain record doesn't have {@link TerrainFormat#TAG}, and a section without records
     * has no tags.
     */
    static NBTTagCompound mergeSection(int sectionY, Map<RecordKey, byte[]> payloads) throws IOException {
        NBTTagCompound sectionTag = new NBTTagCompound();
        for (Map.Entry<RecordKey, byte[]> payload : payloads.entrySet()) {
            RecordKey key = payload.getKey();
            if (key.sectionY() != sectionY) {
                continue;
            }
            switch (key.type()) {
                case TERRAIN -> sectionTag.setByteArray(TerrainFormat.TAG, payload.getValue());
                case CONTENTS -> mergeContents(readNbt(payload.getValue()), sectionTag);
                case MANAGER_DATA -> mergeManagerData(key.manager(), readNbt(payload.getValue()), sectionTag);
                case COLUMN, MANAGER_NAMES, INDEX -> {}
            }
        }
        return sectionTag;
    }

    private static void mergeContents(NBTTagCompound contents, NBTTagCompound sectionTag) {
        for (String key : getKeys(contents)) {
            if (key.equals(SECTION_TAGS)) {
                NBTTagCompound sectionTags = contents.getCompoundTag(SECTION_TAGS);
                for (String sectionKey : getKeys(sectionTags)) {
                    sectionTag.setTag(sectionKey, sectionTags.getTag(sectionKey));
                }
            } else {
                sectionTag.setTag(key, contents.getTag(key));
            }
        }
    }

    private static NBTTagCompound readNbt(byte[] payload) throws IOException {
        return CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(payload)));
    }

    private static void mergeManagerData(String manager, NBTTagCompound data, NBTTagCompound owner) {
        ManagerName name = ManagerName.parse(manager);
        NBTTagCompound domain = owner.getCompoundTag(name.domain());
        domain.setTag(name.id(), data);
        owner.setTag(name.domain(), domain);
    }

    /** The two parts of a name in {@code DataRegistry.getRegisteredManagers()}, such as {@code minecraft:lighting}. */
    @Desugar
    private record ManagerName(String domain, String id) {

        static ManagerName parse(String manager) {
            int separator = manager.indexOf(':');
            return new ManagerName(manager.substring(0, separator), manager.substring(separator + 1));
        }
    }
}
