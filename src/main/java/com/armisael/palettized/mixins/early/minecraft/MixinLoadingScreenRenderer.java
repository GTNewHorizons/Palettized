package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.client.LoadingScreenRenderer;
import net.minecraft.client.resources.I18n;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import com.armisael.palettized.world.ChunkStorage;
import com.armisael.palettized.world.WorldConversion;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

/** Shows the progress of the conversion pass and of the close on the loading screen of a singleplayer world. */
@Mixin(LoadingScreenRenderer.class)
public abstract class MixinLoadingScreenRenderer {

    @Shadow
    private String currentlyDisplayedText;
    @Shadow
    private String field_73727_a;

    // the client thread draws the loading screen through this method while it waits for the integrated server
    @WrapMethod(method = "setLoadingProgress")
    private void palettized$showProgress(int percent, Operation<Void> original) {
        WorldConversion.PassProgress pass = WorldConversion.getProgress();
        ChunkStorage.CloseProgress close = ChunkStorage.getCloseProgress();
        if (pass != null) {
            String detail = I18n.format(
                "palettized.conversion.progress",
                pass.doneFiles(),
                pass.regionFiles(),
                pass.convertedChunks(),
                pass.seconds());
            palettized$draw(I18n.format("palettized.conversion.title"), detail, pass.getPercent(), original);
        } else if (close != null) {
            String detail = I18n.format("palettized.close.progress", close.compactedFiles(), close.files());
            palettized$draw(I18n.format("palettized.close.title"), detail, close.getPercent(), original);
        } else {
            original.call(percent);
        }
    }

    @Unique
    private void palettized$draw(String title, String detail, int percent, Operation<Void> original) {
        String screenTitle = currentlyDisplayedText;
        String screenDetail = field_73727_a;
        try {
            currentlyDisplayedText = title;
            field_73727_a = detail;
            original.call(percent);
        } finally {
            currentlyDisplayedText = screenTitle;
            field_73727_a = screenDetail;
        }
    }
}
