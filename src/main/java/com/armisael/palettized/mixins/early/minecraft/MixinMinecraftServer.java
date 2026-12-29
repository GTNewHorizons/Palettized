package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.server.MinecraftServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.armisael.palettized.world.ChunkStorage;

/**
 * Closes the Palettized files before the server counts as stopped, and before the game deletes a hardcore world. The
 * client can open the next world right after the server stops.
 */
@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer {

    @Inject(method = "stopServer", at = @At("RETURN"))
    private void palettized$closePalettizedFiles(CallbackInfo ci) {
        ChunkStorage.closeAll();
    }

    // Windows can't delete an open file, and WorldServer.flush() doesn't wait until the files are closed
    @Inject(
        method = "deleteWorldAndStopServer",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/storage/ISaveFormat;deleteWorldDirectory(Ljava/lang/String;)Z"))
    private void palettized$closeDeletedFiles(CallbackInfo ci) {
        ChunkStorage.closeAll();
    }
}
