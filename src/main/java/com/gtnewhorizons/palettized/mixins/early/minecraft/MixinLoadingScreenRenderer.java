package com.gtnewhorizons.palettized.mixins.early.minecraft;

import net.minecraft.client.LoadingScreenRenderer;
import net.minecraft.client.resources.I18n;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import com.gtnewhorizons.palettized.world.WorldConversion;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

/** Shows the progress of the conversion pass on the loading screen of a singleplayer world. */
@Mixin(LoadingScreenRenderer.class)
public abstract class MixinLoadingScreenRenderer {

    @Shadow
    private String currentlyDisplayedText;
    @Shadow
    private String field_73727_a;

    // the integrated server converts the world while the client thread waits, and the client thread draws the loading
    // screen through this method about every 200 ms. The pass's text and percentage replace the screen's for one draw
    @WrapMethod(method = "setLoadingProgress")
    private void palettized$showConversionProgress(int percent, Operation<Void> original) {
        WorldConversion.PassProgress progress = WorldConversion.getProgress();
        if (progress == null) {
            original.call(percent);
            return;
        }
        String title = currentlyDisplayedText;
        String detail = field_73727_a;
        try {
            currentlyDisplayedText = I18n.format("palettized.conversion.title");
            field_73727_a = I18n.format(
                "palettized.conversion.progress",
                progress.doneFiles(),
                progress.regionFiles(),
                progress.rewrittenChunks(),
                progress.seconds());
            original.call(progress.getPercent());
        } finally {
            currentlyDisplayedText = title;
            field_73727_a = detail;
        }
    }
}
