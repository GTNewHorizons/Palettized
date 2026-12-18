package com.gtnewhorizons.palettized.section;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.util.StatCollector;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.falsepattern.chunk.api.DataManager;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.biome.ColumnBiomes;
import com.gtnewhorizons.palettized.biome.PalettizedColumn;
import com.gtnewhorizons.palettized.height.ColumnHeights;
import com.gtnewhorizons.palettized.state.StateStorage;

/**
 * Saves and sends section palettes ({@link PalettizedFormat}), section light ({@link SectionLight}) and column
 * biomes ({@link ColumnBiomes}), and saves column heights ({@link ColumnHeights}). {@link Palettized#postInit}
 * disables the managers of EndlessIDs and vanilla that saved these. Sections saved by EndlessIDs load through
 * {@link EndlessIdsFormat}.
 */
public final class PalettizedBlockManager implements DataManager.SubChunkDataManager, DataManager.ChunkDataManager,
    DataManager.PacketDataManager, DataManager.CubicPacketDataManager, DataManager.BlockPacketDataManager {

    private static final int SECTIONS = 16;

    // ChunkAPI warns and backs the world up when the version changes, so the version is the save layout and changes
    // only with the format
    private static final int SAVE_VERSION = 2;
    private static final String LIGHT_POPULATED_TAG = "LightPopulated";

    @Override
    public String domain() {
        return Palettized.MODID;
    }

    @Override
    public String id() {
        return "blocks";
    }

    @Override
    public String version() {
        return Integer.toString(SAVE_VERSION);
    }

    @Nullable
    @Override
    public String newInstallDescription() {
        return translateLines("palettized.chunkapi.install.1", "palettized.chunkapi.install.2");
    }

    // ChunkAPI saves this text in level.dat. Without Palettized, ChunkAPI shows the saved text, so the text is
    // translated here
    @Override
    public String uninstallMessage() {
        return translateLines("palettized.chunkapi.uninstall.1", "palettized.chunkapi.uninstall.2");
    }

    // ChunkAPI's dialog centers each line without a wrap
    private static String translateLines(String... lineKeys) {
        List<String> lines = new ArrayList<>();
        for (String lineKey : lineKeys) {
            lines.add(StatCollector.translateToLocal(lineKey));
        }
        return String.join("\n", lines);
    }

    @Nullable
    @Override
    public String versionChangeMessage(String priorVersion) {
        return version().equals(priorVersion) ? null : translateLines("palettized.chunkapi.version_change");
    }

    // a section saved before Palettized has EndlessIDs' tags in the section tag itself
    @Override
    public boolean subChunkPrivilegedAccess() {
        return true;
    }

    @Override
    public void writeSubChunkToNBT(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        PalettizedFormat.writeNbt(section, sectionTag);
        SectionLight.writeNbt(chunk, section, sectionTag);
    }

    @Override
    public void readSubChunkFromNBT(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        if (PalettizedFormat.hasPalette(sectionTag)) {
            PalettizedFormat.readNbt(chunk, section, sectionTag);
        } else {
            EndlessIdsFormat.readSectionNbt(section, sectionTag);
        }
        SectionLight.readNbt(chunk, section, sectionTag);
    }

    @Override
    public void cloneSubChunk(Chunk fromChunk, ExtendedBlockStorage from, ExtendedBlockStorage to) {
        PalettizedFormat.copySection(from, to);
        SectionLight.copySection(from, to);
    }

    // old saves have EndlessIDs' or vanilla's biome tag in the chunk tag
    @Override
    public boolean chunkPrivilegedAccess() {
        return true;
    }

    @Override
    public void writeChunkToNBT(Chunk chunk, NBTTagCompound levelTag) {
        PalettizedColumn column = (PalettizedColumn) chunk;
        column.palettized$narrowBiomes();
        ColumnBiomes.writeNbt(column.palettized$getBiomes(), levelTag);
        ColumnHeights.writeNbt(chunk.heightMap, levelTag);
        levelTag.setBoolean(LIGHT_POPULATED_TAG, chunk.isLightPopulated);
    }

    /** A damaged biome tag leaves the biomes unset, and a damaged height tag leaves the heights at 0. */
    @Override
    public void readChunkFromNBT(Chunk chunk, NBTTagCompound levelTag) {
        PalettizedColumn column = (PalettizedColumn) chunk;
        try {
            column.palettized$setBiomes(ColumnBiomes.readNbt(levelTag));
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.error("biomes.damaged chunkX={} chunkZ={}", chunk.xPosition, chunk.zPosition, exception);
            column.palettized$setBiomes(ColumnBiomes.getUnset());
        }
        try {
            chunk.heightMap = ColumnHeights.readNbt(levelTag);
        } catch (IllegalArgumentException exception) {
            Palettized.LOG.error("heights.damaged chunkX={} chunkZ={}", chunk.xPosition, chunk.zPosition, exception);
            chunk.heightMap = new int[ColumnHeights.SIZE];
        }
        chunk.isLightPopulated = levelTag.getBoolean(LIGHT_POPULATED_TAG);
    }

    @Override
    public void cloneChunk(Chunk from, Chunk to) {
        PalettizedArray<?> biomes = ((PalettizedColumn) from).palettized$getBiomes();
        ((PalettizedColumn) to).palettized$setBiomes(ColumnBiomes.copy(biomes));
        to.heightMap = from.heightMap.clone();
        to.isLightPopulated = from.isLightPopulated;
    }

    @Override
    public int maxPacketSize() {
        return SECTIONS * (PalettizedFormat.MAX_SECTION_PACKET_BYTES + SectionLight.MAX_SECTION_PACKET_BYTES)
            + ColumnBiomes.MAX_PACKET_BYTES;
    }

    // biomes go only in the first packet of a chunk
    @Override
    public void writeToBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer buffer) {
        PalettizedFormat.writeChunkPacket(chunk, subChunkMask, buffer);
        SectionLight.writeChunkPacket(chunk, subChunkMask, buffer);
        if (forceUpdate) {
            ColumnBiomes.writePacket(((PalettizedColumn) chunk).palettized$getBiomes(), buffer);
        }
    }

    @Override
    public void readFromBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer buffer) {
        PalettizedFormat.readChunkPacket(chunk, subChunkMask, buffer);
        SectionLight.readChunkPacket(chunk, subChunkMask, buffer);
        if (forceUpdate) {
            ((PalettizedColumn) chunk).palettized$setBiomes(ColumnBiomes.readPacket(buffer));
        }
    }

    @Override
    public int maxPacketSizeCubic() {
        return PalettizedFormat.MAX_SECTION_PACKET_BYTES + SectionLight.MAX_SECTION_PACKET_BYTES;
    }

    @Override
    public void writeToBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedFormat.writeSectionPacket(section, buffer);
        SectionLight.writeSectionPacket(chunk, section, buffer);
    }

    @Override
    public void readFromBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedFormat.readSectionPacket(section, buffer);
        SectionLight.readSectionPacket(chunk, section, buffer);
    }

    // ChunkAPI sets the packet's block and metadata from the chunk before this call. ChunkAPI passes x and z within the
    // chunk, and CubicChunks passes world coordinates
    @Override
    public void writeBlockToPacket(Chunk chunk, int x, int y, int z, S23PacketBlockChange packet) {
        PalettizedSection section = PalettizedSection.findSection(chunk, y);
        BlockState state = section != null ? section.palettized$getState(x & 15, y & 15, z & 15) : null;
        boolean hasSavedValues = state != null && state.getDefinition()
            .hasSavedProperties();
        ((PalettizedBlockChange) packet).palettized$setSavedState(hasSavedValues ? state : null);
    }

    // the client calls this after World.setBlock() has set the packet's block and metadata with default saved values
    @Override
    public void readBlockFromPacket(Chunk chunk, int x, int y, int z, S23PacketBlockChange packet) {
        BlockState state = findSavedState(packet);
        PalettizedSection section = PalettizedSection.findSection(chunk, y);
        if (state == null || section == null) {
            return;
        }
        BlockState current = section.palettized$getState(x & 15, y & 15, z & 15);
        boolean isSameBlock = current.getBlock() == state.getBlock() && current.getMetadata() == state.getMetadata();
        if (isSameBlock && current != state) {
            section.palettized$setState(x & 15, y & 15, z & 15, state);
            int worldX = chunk.xPosition << 4 | x;
            int worldZ = chunk.zPosition << 4 | z;
            chunk.worldObj.markBlockRangeForRenderUpdate(worldX, y, worldZ, worldX, y, worldZ);
        }
    }

    // ForgeHooks.onBlockBreakEvent() sets the packet's block to air after ChunkAPI calls writeBlockToPacket(). Drop the
    // saved values of another block or metadata
    @Nullable
    private static BlockState findSavedState(S23PacketBlockChange packet) {
        BlockState state = ((PalettizedBlockChange) packet).palettized$getSavedState();
        boolean isPacketState = state != null && state.getBlock() == packet.field_148883_d
            && state.getMetadata() == packet.field_148884_e;
        return isPacketState ? state : null;
    }

    // EndlessIDs' two managers write the block ID as an int and the metadata as a short. The saved values follow as the
    // index plus 1, with 0 for a state without saved properties
    @Override
    public void writeBlockPacketToBuffer(S23PacketBlockChange packet, PacketBuffer buffer) throws IOException {
        buffer.writeInt(Block.getIdFromBlock(packet.field_148883_d));
        buffer.writeShort(packet.field_148884_e & StateStorage.MAX_METADATA);
        BlockState state = findSavedState(packet);
        buffer.writeVarIntToBuffer(state != null ? state.getSavedIndex() + 1 : 0);
    }

    @Override
    public void readBlockPacketFromBuffer(S23PacketBlockChange packet, PacketBuffer buffer) throws IOException {
        packet.field_148883_d = Block.getBlockById(buffer.readInt());
        packet.field_148884_e = buffer.readUnsignedShort();
        int savedIndex = buffer.readVarIntFromBuffer() - 1;
        BlockState state = savedIndex < 0 ? null
            : BlockStates.getState(packet.field_148883_d, packet.field_148884_e)
                .withSavedIndex(savedIndex);
        ((PalettizedBlockChange) packet).palettized$setSavedState(state);
    }
}
