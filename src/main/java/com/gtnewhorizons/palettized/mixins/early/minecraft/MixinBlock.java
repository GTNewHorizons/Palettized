package com.gtnewhorizons.palettized.mixins.early.minecraft;

import javax.annotation.Nullable;

import net.minecraft.block.Block;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import com.gtnewhorizons.palettized.state.BlockState;
import com.gtnewhorizons.palettized.state.BlockStateHolder;

/** Adds the states of each block to the block, so a lookup of a state by metadata is a field read and an array read. */
@Mixin(Block.class)
public abstract class MixinBlock implements BlockStateHolder {

    @Unique
    @Nullable
    private volatile BlockState[] palettized$states;

    @Nullable
    @Override
    public BlockState[] palettized$getStates() {
        return palettized$states;
    }

    @Override
    public void palettized$setStates(BlockState[] states) {
        palettized$states = states;
    }
}
