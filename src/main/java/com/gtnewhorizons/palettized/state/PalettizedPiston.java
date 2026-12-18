package com.gtnewhorizons.palettized.state;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;

/**
 * {@code MixinTileEntityPiston} adds the state of the moving block to
 * {@link net.minecraft.tileentity.TileEntityPiston}.
 */
public interface PalettizedPiston {

    void palettized$setMovedState(BlockState state);
}
