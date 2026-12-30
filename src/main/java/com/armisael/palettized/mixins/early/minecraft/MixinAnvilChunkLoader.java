package com.armisael.palettized.mixins.early.minecraft;

import java.io.File;
import java.io.IOException;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.armisael.palettized.world.ChunkStorage;

/**
 * Reads and writes chunks in Palettized files in place of region files. Each handler runs before vanilla's first use of
 * the region file and returns, so the mixins of other mods on these methods still apply.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class MixinAnvilChunkLoader {

    @Shadow
    @Final
    public File chunkSaveLocation;

    @Shadow(remap = false)
    protected abstract Object[] checkedReadChunkFromNBT__Async(World world, int x, int z, NBTTagCompound chunkTag);

    // Thermos calls another overload of `RegionFileCache.createOrLoadRegionFile()`. Inject at the field read
    @Inject(
        method = "chunkExists",
        remap = false,
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/world/chunk/storage/AnvilChunkLoader;chunkSaveLocation:Ljava/io/File;",
            opcode = Opcodes.GETFIELD,
            remap = true),
        cancellable = true)
    private void palettized$findChunk(World world, int x, int z, CallbackInfoReturnable<Boolean> cir) {
        ChunkStorage storage = ChunkStorage.of(chunkSaveLocation);
        cir.setReturnValue(world.isRemote ? storage.canFileHaveChunk(x, z) : storage.canLoadChunk(x, z));
    }

    @Inject(
        method = "loadChunk__Async",
        remap = false,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/RegionFileCache;getChunkInputStream(Ljava/io/File;II)Ljava/io/DataInputStream;",
            remap = true),
        cancellable = true)
    private void palettized$readChunk(World world, int x, int z, CallbackInfoReturnable<Object[]> cir)
        throws IOException {
        ChunkStorage storage = ChunkStorage.of(chunkSaveLocation);
        // Some mods read saved chunks for the client's world. loadChunk() would change which chunks writeChunk() skips
        NBTTagCompound chunkTag = world.isRemote ? storage.readChunk(x, z) : storage.loadChunk(x, z);
        cir.setReturnValue(chunkTag != null ? checkedReadChunkFromNBT__Async(world, x, z, chunkTag) : null);
    }

    @Inject(method = "writeChunkNBTTags", at = @At("HEAD"), cancellable = true)
    private void palettized$writeChunk(@Coerce Object pendingChunk, CallbackInfo ci) throws IOException {
        AccessorPendingChunk pending = (AccessorPendingChunk) pendingChunk;
        ChunkCoordIntPair position = pending.palettized$getPosition();
        ChunkStorage.of(chunkSaveLocation)
            .writeChunk(position.chunkXPos, position.chunkZPos, pending.palettized$getChunkTag());
        ci.cancel();
    }

    @Inject(method = "writeNextIO", at = @At("RETURN"))
    private void palettized$finishSave(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) {
            ChunkStorage.of(chunkSaveLocation)
                .onQueueEmpty();
        }
    }
}
