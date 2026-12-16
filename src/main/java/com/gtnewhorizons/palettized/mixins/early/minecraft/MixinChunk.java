package com.gtnewhorizons.palettized.mixins.early.minecraft;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizons.palettized.section.PalettizedSection;
import com.gtnewhorizons.palettized.state.PistonMoves;
import com.gtnewhorizons.palettized.state.StateStorage;

/**
 * Sets the block, the metadata, and the saved values of a block change in one step. {@link PistonMoves} gets the state
 * that a moving block of a piston overwrites.
 */
@Mixin(Chunk.class)
public abstract class MixinChunk {

    @Shadow
    @Final
    public int xPosition;
    @Shadow
    @Final
    public int zPosition;

    // vanilla sets the block, then the metadata. The section would store the block with the old metadata as a state
    // of its own, then replace the state. The handler takes the metadata from the arguments of `func_150807_a()`
    @Redirect(
        method = "func_150807_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;func_150818_a(IIILnet/minecraft/block/Block;)V"))
    private void palettized$setBlockAndMetadata(ExtendedBlockStorage section, int x, int y, int z, Block block,
        int chunkX, int worldY, int chunkZ, Block changedBlock, int metadata) {
        PalettizedSection palettizedSection = (PalettizedSection) section;
        int worldX = xPosition << 4 | x;
        int worldZ = zPosition << 4 | z;
        if (block == Blocks.piston_extension) {
            PistonMoves.keepOverwrittenState(worldX, worldY, worldZ, palettizedSection.palettized$getState(x, y, z));
        }
        BlockState pending = StateStorage.takePendingState(worldX, worldY, worldZ, block, metadata);
        if (pending != null) {
            palettizedSection.palettized$setState(x, y, z, pending);
        } else {
            palettizedSection.palettized$setBlockState(x, y, z, block, metadata);
        }
    }
}
