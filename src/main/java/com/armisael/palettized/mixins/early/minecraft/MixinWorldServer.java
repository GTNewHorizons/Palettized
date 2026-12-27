package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.util.IProgressUpdate;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.armisael.palettized.world.ChunkStorage;

/** Flushes the Palettized files of a dimension when a save of the dimension ends, and closes them on unload. */
@Mixin(WorldServer.class)
public abstract class MixinWorldServer {

    @Shadow
    public ChunkProviderServer theChunkProviderServer;

    @Inject(method = "saveAllChunks", at = @At("RETURN"))
    private void palettized$endSave(boolean saveAll, IProgressUpdate progress, CallbackInfo ci) {
        if (palettized$hasPalettizedFiles()) {
            ChunkStorage.endSave((AnvilChunkLoader) theChunkProviderServer.currentChunkLoader);
        }
    }

    // vanilla waits for the file IO thread in this method, so every chunk is written
    @Inject(method = "flush", at = @At("RETURN"))
    private void palettized$closePalettizedFiles(CallbackInfo ci) {
        if (palettized$hasPalettizedFiles()) {
            ChunkStorage.of(((AnvilChunkLoader) theChunkProviderServer.currentChunkLoader).chunkSaveLocation)
                .close();
        }
    }

    @Unique
    private boolean palettized$hasPalettizedFiles() {
        return theChunkProviderServer.currentChunkLoader instanceof AnvilChunkLoader;
    }
}
