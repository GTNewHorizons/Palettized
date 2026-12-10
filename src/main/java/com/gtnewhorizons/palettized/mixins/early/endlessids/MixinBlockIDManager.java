package com.gtnewhorizons.palettized.mixins.early.endlessids;

import java.nio.ByteBuffer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import com.falsepattern.endlessids.managers.BlockIDManager;
import com.gtnewhorizons.palettized.section.EndlessIdsFormat;

/**
 * Reads and writes the block ID palette of a section in EndlessIDs' format for code that calls EndlessIDs' manager
 * itself. ChunkAPI doesn't call the manager with Palettized loaded, but HydroEnergy creates the manager and calls it
 * for its own chunk packets.
 */
@Mixin(value = BlockIDManager.class, remap = false)
public abstract class MixinBlockIDManager {

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void writeToBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer data) {
        EndlessIdsFormat.BLOCK_IDS.writeChunkPacket(chunk, subChunkMask, data);
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void readFromBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer buffer) {
        EndlessIdsFormat.BLOCK_IDS.readChunkPacket(chunk, subChunkMask, buffer);
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void writeToBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer data) {
        EndlessIdsFormat.BLOCK_IDS.writeCubePacket(section, data);
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void readFromBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer data) {
        EndlessIdsFormat.BLOCK_IDS.readCubePacket(section, data);
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void writeSubChunkToNBT(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound nbt) {
        EndlessIdsFormat.BLOCK_IDS.writeNbt(section, nbt);
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void readSubChunkFromNBT(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound nbt) {
        EndlessIdsFormat.BLOCK_IDS.readNbt(section, nbt);
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void cloneSubChunk(Chunk fromChunk, ExtendedBlockStorage from, ExtendedBlockStorage to) {
        EndlessIdsFormat.BLOCK_IDS.copySection(from, to);
    }
}
