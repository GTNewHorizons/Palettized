package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.ChunkCoordIntPair;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads the fields of a chunk that waits for its save, whose class is package-private. */
@Mixin(targets = "net.minecraft.world.chunk.storage.AnvilChunkLoader$PendingChunk")
public interface AccessorPendingChunk {

    @Accessor("chunkCoordinate")
    ChunkCoordIntPair palettized$getPosition();

    @Accessor("nbtTags")
    NBTTagCompound palettized$getChunkTag();
}
