package com.gtnewhorizons.palettized.mixins.early.minecraft;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizons.palettized.state.PalettizedPiston;
import com.gtnewhorizons.palettized.state.PistonMoves;
import com.gtnewhorizons.palettized.state.StateStorage;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

/** Stores the saved values of a moving block, and places the block with the values. */
@Mixin(TileEntityPiston.class)
public abstract class MixinTileEntityPiston implements PalettizedPiston {

    @Shadow
    private Block storedBlock;
    @Shadow
    private int storedMetadata;

    @Unique
    @Nullable
    private BlockState palettized$movedState;

    @Override
    public void palettized$setMovedState(BlockState state) {
        palettized$movedState = state;
    }

    @WrapOperation(
        method = { "clearPistonTileEntity", "updateEntity" },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;setBlock(IIILnet/minecraft/block/Block;II)Z"))
    private boolean palettized$placeMovedState(World world, int x, int y, int z, Block block, int metadata, int flags,
        Operation<Boolean> original) {
        BlockState state = palettized$movedState;
        if (state == null) {
            return original.call(world, x, y, z, block, metadata, flags);
        }
        return StateStorage
            .setBlockWithState(x, y, z, state, () -> original.call(world, x, y, z, block, metadata, flags));
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void palettized$readSavedValues(NBTTagCompound compound, CallbackInfo callback) {
        palettized$movedState = PistonMoves.readSavedValues(compound, storedBlock, storedMetadata);
    }

    @Inject(method = "writeToNBT", at = @At("RETURN"))
    private void palettized$writeSavedValues(NBTTagCompound compound, CallbackInfo callback) {
        if (palettized$movedState != null) {
            PistonMoves.writeSavedValues(palettized$movedState, compound);
        }
    }
}
