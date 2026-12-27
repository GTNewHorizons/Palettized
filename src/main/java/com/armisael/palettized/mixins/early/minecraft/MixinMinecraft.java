package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.client.LoadingScreenRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.armisael.palettized.world.ChunkStorage;

/** Draws the loading screen while the client waits for the integrated server to close the world. */
@Mixin(Minecraft.class)
public abstract class MixinMinecraft {

    @Shadow
    public LoadingScreenRenderer loadingScreen;
    @Shadow
    volatile boolean running;

    @Inject(
        method = "loadWorld(Lnet/minecraft/client/multiplayer/WorldClient;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Ljava/lang/Thread;sleep(J)V", remap = false))
    private void palettized$showCloseProgress(WorldClient world, String message, CallbackInfo ci) {
        // setLoadingProgress() throws while the game exits
        if (loadingScreen != null && running && ChunkStorage.getCloseProgress() != null) {
            loadingScreen.setLoadingProgress(-1);
        }
    }
}
