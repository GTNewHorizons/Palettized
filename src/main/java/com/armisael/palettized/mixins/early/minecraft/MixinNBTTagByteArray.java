package com.armisael.palettized.mixins.early.minecraft;

import java.io.DataOutput;
import java.io.IOException;

import net.minecraft.nbt.NBTTagByteArray;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.armisael.palettized.section.TerrainTag;

/** Writes the encoded bytes of a {@link TerrainTag}. A subclass can't override the package-private {@code write()}. */
@Mixin(NBTTagByteArray.class)
public abstract class MixinNBTTagByteArray {

    @Inject(method = "write", at = @At("HEAD"), cancellable = true)
    private void palettized$writeTerrain(DataOutput output, CallbackInfo ci) throws IOException {
        if ((Object) this instanceof TerrainTag) {
            byte[] terrain = ((TerrainTag) (Object) this).func_150292_c();
            output.writeInt(terrain.length);
            output.write(terrain);
            ci.cancel();
        }
    }
}
