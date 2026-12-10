package com.gtnewhorizons.palettized.section;

import java.io.IOException;
import java.nio.ByteBuffer;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.falsepattern.chunk.api.DataManager;
import com.gtnewhorizons.palettized.Palettized;
import com.gtnewhorizons.palettized.Tags;

/**
 * Saves and sends the block ID and metadata palettes of sections in {@link PalettizedFormat}, in place of EndlessIDs'
 * block ID and metadata managers. A section saved in EndlessIDs' format loads through {@link EndlessIdsFormat}.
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

    @Override
    public String version() {
        return Tags.VERSION;
    }

    @Nullable
    @Override
    public String newInstallDescription() {
        // ChunkAPI's dialog centers each line without a wrap
        return "This world will be converted to the Palettized Mod format.\n"
            + "Every chunk is converted when the world loads. It may take a while";
    }

    @Override
    public String uninstallMessage() {
        // ChunkAPI's dialog centers each line without a wrap
        return "This world was saved in the Palettized Mod format.\n"
            + "If this world is loaded without Palettized installed, chunk data will be lost.";
    }

    @Nullable
    @Override
    public String versionChangeMessage(String priorVersion) {
        return null;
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
        EndlessIdsFormat.BLOCK_IDS.readNbt(section, sectionTag);
        EndlessIdsFormat.METADATA.readNbt(section, sectionTag);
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

    // the block ID as an int and the metadata as a short, as EndlessIDs' two managers write them
    @Override
    public void writeBlockPacketToBuffer(S23PacketBlockChange packet, PacketBuffer buffer) throws IOException {
        buffer.writeInt(Block.getIdFromBlock(packet.field_148883_d));
        buffer.writeShort(packet.field_148884_e & 0xFFFF);
    }

    @Override
    public void readBlockPacketFromBuffer(S23PacketBlockChange packet, PacketBuffer buffer) throws IOException {
        packet.field_148883_d = Block.getBlockById(buffer.readInt());
        packet.field_148884_e = buffer.readUnsignedShort();
    }
}
