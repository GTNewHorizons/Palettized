package com.armisael.palettized.state;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;

/**
 * {@code MixinTileEntityPiston} adds the state of the moving block to
 * {@link net.minecraft.tileentity.TileEntityPiston}.
 */
public interface IPalettizedPiston {

    void palettized$setMovedState(BlockState state);
}
