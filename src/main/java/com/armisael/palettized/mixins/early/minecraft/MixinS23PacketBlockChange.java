package com.armisael.palettized.mixins.early.minecraft;

import javax.annotation.Nullable;

import net.minecraft.network.play.server.S23PacketBlockChange;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import com.armisael.palettized.section.IPalettizedBlockChange;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;

/** Adds the state with saved values to a block change packet. */
@Mixin(S23PacketBlockChange.class)
public abstract class MixinS23PacketBlockChange implements IPalettizedBlockChange {

    @Unique
    @Nullable
    private BlockState palettized$savedState;

    @Nullable
    @Override
    public BlockState palettized$getSavedState() {
        return palettized$savedState;
    }

    @Override
    public void palettized$setSavedState(@Nullable BlockState state) {
        palettized$savedState = state;
    }
}
