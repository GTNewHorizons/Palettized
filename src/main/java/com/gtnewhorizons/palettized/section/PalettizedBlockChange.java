package com.gtnewhorizons.palettized.section;

import javax.annotation.Nullable;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;

/**
 * {@code MixinS23PacketBlockChange} adds the state to
 * {@link net.minecraft.network.play.server.S23PacketBlockChange}. The state is null for a block without saved
 * properties.
 */
public interface PalettizedBlockChange {

    @Nullable
    BlockState palettized$getSavedState();

    void palettized$setSavedState(@Nullable BlockState state);
}
