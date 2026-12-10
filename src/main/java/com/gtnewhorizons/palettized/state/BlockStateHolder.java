package com.gtnewhorizons.palettized.state;

import javax.annotation.Nullable;

/**
 * Gives each {@link net.minecraft.block.Block} an array of its states by metadata. {@code MixinBlock} implements this
 * interface.
 */
public interface BlockStateHolder {

    /** Returns null for a block without a state. A slot of a metadata value without a state is null. */
    @Nullable
    BlockState[] palettized$getStates();

    void palettized$setStates(BlockState[] states);
}
