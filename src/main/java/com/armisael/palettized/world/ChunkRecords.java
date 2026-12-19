package com.armisael.palettized.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.MathHelper;
import net.minecraftforge.common.util.Constants;

import com.armisael.palettized.section.TerrainFormat;
import com.armisael.palettized.worldformat.RecordKey;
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
        NBTTagCompound column = copyTags(chunkTag);
        NBTTagCompound level = copyTags(chunkTag.getCompoundTag(LEVEL));
        column.setTag(LEVEL, level);
        NBTTagCompound[] contents = new NBTTagCompound[SECTIONS];
        for (String list : new String[] { ENTITIES, TILE_ENTITIES, TILE_TICKS }) {
            splitBySection(level.getTagList(list, Constants.NBT.TAG_COMPOUND), list, contents);
            level.removeTag(list);
        }
        NBTTagList sections = level.getTagList(SECTION_LIST, Constants.NBT.TAG_COMPOUND);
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
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound sectionTag = copyTags(sections.getCompoundTagAt(i));
            int y = sectionTag.getByte(SECTION_Y);
            if (y < 0 || y >= SECTIONS) {
                throw new IOException("Section at height " + y + " (expected 0 to " + (SECTIONS - 1) + ")");
            }
            byte[] terrain = TerrainFormat.readSectionTag(sectionTag);
            if (!TerrainFormat.isEmpty(terrain)) {
                payloads.put(RecordKey.createTerrain(y), terrain);
            }
            TerrainFormat.removeTags(sectionTag);
            sectionTag.removeTag(SECTION_Y);
            moveManagerData(sectionTag, managers, y, managerData);
            if (!sectionTag.hasNoTags()) {
                getOrCreate(contents, y).setTag(SECTION_TAGS, sectionTag);
            }
        }
        for (int y = 0; y < SECTIONS; y++) {
            if (contents[y] != null) {
                payloads.put(RecordKey.createContents(y), writeNbt(contents[y]));
            }
        }
        payloads.putAll(managerData);
        return payloads;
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
        NBTTagCompound chunkTag = readNbt(payloads.get(RecordKey.COLUMN));
        NBTTagCompound level = chunkTag.getCompoundTag(LEVEL);
        chunkTag.setTag(LEVEL, level);
        level.setInteger(X, chunkX);
        level.setInteger(Z, chunkZ);
        level.setTag(ENTITIES, new NBTTagList());
        level.setTag(TILE_ENTITIES, new NBTTagList());
        NBTTagCompound[] sections = new NBTTagCompound[SECTIONS];
        for (Map.Entry<RecordKey, byte[]> payload : payloads.entrySet()) {
            RecordKey key = payload.getKey();
            // CubicChunks saves sections above the height of a world without CubicChunks
            if (key.sectionY() >= SECTIONS) {
                continue;
            }
            switch (key.type()) {
                case TERRAIN -> getOrCreate(sections, key.sectionY())
                    .setByteArray(TerrainFormat.TAG, payload.getValue());
                case CONTENTS -> mergeContents(readNbt(payload.getValue()), level, sections, key.sectionY());
                case MANAGER_DATA -> {
                    NBTTagCompound owner = key.sectionY() == RecordKey.WHOLE_COLUMN ? level
                        : getOrCreate(sections, key.sectionY());
                    mergeManagerData(key.manager(), readNbt(payload.getValue()), owner);
                }
                case COLUMN, MANAGER_NAMES, INDEX -> {}
            }
        }
        NBTTagList sectionList = new NBTTagList();
        for (int y = 0; y < SECTIONS; y++) {
            if (sections[y] != null) {
                sections[y].setByte(SECTION_Y, (byte) y);
                if (!TerrainFormat.hasTerrain(sections[y])) {
                    sections[y].setByteArray(TerrainFormat.TAG, TerrainFormat.getEmpty());
                }
                sectionList.appendTag(sections[y]);
            }
        }
        level.setTag(SECTION_LIST, sectionList);
        return chunkTag;
    }

    private static NBTTagCompound readNbt(byte[] payload) throws IOException {
        return CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(payload)));
    }

    private static void mergeContents(NBTTagCompound contents, NBTTagCompound level, NBTTagCompound[] sections, int y) {
        for (String key : new ArrayList<>(getKeys(contents))) {
            if (key.equals(SECTION_TAGS)) {
                NBTTagCompound sectionTags = contents.getCompoundTag(SECTION_TAGS);
                for (String sectionKey : getKeys(sectionTags)) {
                    getOrCreate(sections, y).setTag(sectionKey, sectionTags.getTag(sectionKey));
                }
            } else {
                NBTTagList merged = level.getTagList(key, Constants.NBT.TAG_COMPOUND);
                NBTTagList sectionList = contents.getTagList(key, Constants.NBT.TAG_COMPOUND);
                for (int i = 0; i < sectionList.tagCount(); i++) {
                    merged.appendTag(sectionList.getCompoundTagAt(i));
                }
                level.setTag(key, merged);
            }
        }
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
