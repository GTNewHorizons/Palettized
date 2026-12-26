package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.server.MinecraftServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.armisael.palettized.world.ChunkStorage;

/**
 * Closes the Palettized files before the server counts as stopped. The client can open the next world right after that.
 */
@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer {

    @Inject(method = "stopServer", at = @At("RETURN"))
    private void palettized$closePalettizedFiles(CallbackInfo ci) {
        ChunkStorage.closeAll();
    }
}
