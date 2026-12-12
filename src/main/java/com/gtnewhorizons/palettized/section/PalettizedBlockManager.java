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
import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.state.BlockStates;

/**
 * Saves and sends the state palettes of sections in {@link PalettizedFormat}, in place of EndlessIDs' block ID and
 * metadata managers. A section saved in EndlessIDs' format loads through {@link EndlessIdsFormat}.
 */
public final class PalettizedBlockManager implements DataManager.SubChunkDataManager, DataManager.PacketDataManager,
    DataManager.CubicPacketDataManager, DataManager.BlockPacketDataManager {

    private static final int SECTIONS = 16;

    @Override
    public String domain() {
        return Palettized.MODID;
    }

    @Override
    public String id() {
        return "blocks";
    }

    // ChunkAPI warns and backs the world up when the version changes, so the version is the save layout and changes
    // only with the format
    @Override
    public String version() {
        return Integer.toString(PalettizedFormat.LAYOUT_VERSION);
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
    }

    @Override
    public void readSubChunkFromNBT(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound sectionTag) {
        if (PalettizedFormat.hasPalettes(sectionTag)) {
            PalettizedFormat.readNbt(chunk, section, sectionTag);
            return;
        }
        EndlessIdsFormat.readSectionNbt(section, sectionTag);
    }

    @Override
    public void cloneSubChunk(Chunk fromChunk, ExtendedBlockStorage from, ExtendedBlockStorage to) {
        PalettizedFormat.copySection(from, to);
    }

    @Override
    public int maxPacketSize() {
        return SECTIONS * PalettizedFormat.MAX_SECTION_PACKET_BYTES;
    }

    @Override
    public void writeToBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer buffer) {
        PalettizedFormat.writeChunkPacket(chunk, subChunkMask, buffer);
    }

    @Override
    public void readFromBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer buffer) {
        PalettizedFormat.readChunkPacket(chunk, subChunkMask, buffer);
    }

    @Override
    public int maxPacketSizeCubic() {
        return PalettizedFormat.MAX_SECTION_PACKET_BYTES;
    }

    @Override
    public void writeToBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedFormat.writeSectionPacket(section, buffer);
    }

    @Override
    public void readFromBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer buffer) {
        PalettizedFormat.readSectionPacket(section, buffer);
    }

    @Override
    public void writeBlockToPacket(Chunk chunk, int x, int y, int z, S23PacketBlockChange packet) {}

    @Override
    public void readBlockFromPacket(Chunk chunk, int x, int y, int z, S23PacketBlockChange packet) {}

    // EndlessIDs' two managers write the block ID as an int and the metadata as a short
    @Override
    public void writeBlockPacketToBuffer(S23PacketBlockChange packet, PacketBuffer buffer) throws IOException {
        buffer.writeInt(Block.getIdFromBlock(packet.field_148883_d));
        buffer.writeShort(packet.field_148884_e & BlockStates.MAX_METADATA);
    }

    @Override
    public void readBlockPacketFromBuffer(S23PacketBlockChange packet, PacketBuffer buffer) throws IOException {
        packet.field_148883_d = Block.getBlockById(buffer.readInt());
        packet.field_148884_e = buffer.readUnsignedShort();
    }
}
