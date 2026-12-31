package com.armisael.palettized.mixins.early.endlessids;

import java.nio.ByteBuffer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import com.armisael.palettized.section.EndlessIdsFormat;
import com.falsepattern.endlessids.managers.BlockMetaManager;

/**
 * ChunkAPI doesn't call this manager with Palettized loaded, but other mods can, such as HydroEnergy for its own chunk
 * packets. The manager's methods that only read a section work without an overwrite.
 */
@Mixin(value = BlockMetaManager.class, remap = false)
public abstract class MixinBlockMetaManager {

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void writeToBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer data) {
        EndlessIdsFormat.METADATA.writeSectionPacket(section, data);
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void readFromBuffer(Chunk chunk, ExtendedBlockStorage section, ByteBuffer data) {
        EndlessIdsFormat.METADATA.readSectionPacket(section, data);
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void readFromBuffer(Chunk chunk, int subChunkMask, boolean forceUpdate, ByteBuffer buffer) {
        EndlessIdsFormat.METADATA.readChunkPacket(chunk, subChunkMask, buffer);
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void readSubChunkFromNBT(Chunk chunk, ExtendedBlockStorage section, NBTTagCompound nbt) {
        EndlessIdsFormat.METADATA.readNbt(section, nbt);
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void cloneSubChunk(Chunk fromChunk, ExtendedBlockStorage from, ExtendedBlockStorage to) {
        EndlessIdsFormat.copySection(from, to);
    }
}
