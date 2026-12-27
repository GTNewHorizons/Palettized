package com.armisael.palettized.mixins.early.minecraft;

import net.minecraft.world.ChunkCache;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import com.armisael.palettized.section.IPalettizedSection;
import com.armisael.palettized.state.StateStorage;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.IBlockStateAccess;

/** Reads states with their saved values from the chunks of a {@link ChunkCache}. */
@Mixin(ChunkCache.class)
public abstract class MixinChunkCache implements IBlockStateAccess {

    @Shadow
    private int chunkX;
    @Shadow
    private int chunkZ;
    @Shadow
    private Chunk[][] chunkArray;

    // reads air at the same positions as vanilla's getBlock()
    @Override
    public BlockState gtnhlib$getState(int x, int y, int z) {
        int column = (x >> 4) - chunkX;
        int row = (z >> 4) - chunkZ;
        boolean isInCache = column >= 0 && column < chunkArray.length && row >= 0 && row < chunkArray[column].length;
        Chunk chunk = isInCache ? chunkArray[column][row] : null;
        IPalettizedSection section = chunk != null ? IPalettizedSection.findSection(chunk, y) : null;
        return section != null ? section.palettized$getState(x & 15, y & 15, z & 15) : StateStorage.AIR;
    }
}
