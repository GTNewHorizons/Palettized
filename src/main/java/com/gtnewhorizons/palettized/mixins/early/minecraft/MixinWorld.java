package com.gtnewhorizons.palettized.mixins.early.minecraft;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.palettized.state.PistonMoves;

/** Gives the tile entity of a piston move the state of the moving block. */
@Mixin(World.class)
public abstract class MixinWorld {

    @Inject(method = "setTileEntity", at = @At("HEAD"))
    private void palettized$attachMovedState(int x, int y, int z, TileEntity tileEntity, CallbackInfo callback) {
        if (tileEntity instanceof TileEntityPiston piston) {
            PistonMoves.attachMovedState((World) (Object) this, x, y, z, piston);
        }
    }
}
