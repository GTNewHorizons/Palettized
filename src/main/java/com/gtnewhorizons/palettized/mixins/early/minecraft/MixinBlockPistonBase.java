package com.gtnewhorizons.palettized.mixins.early.minecraft;

import net.minecraft.block.BlockPistonBase;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;

import com.gtnewhorizons.palettized.state.PistonMoves;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

/** Tracks the blocks that a piston event moves, for {@link PistonMoves}. */
@Mixin(BlockPistonBase.class)
public abstract class MixinBlockPistonBase {

    // Et Futurum's better pistons replace the method body. The wrapper applies to that body too
    @WrapMethod(method = "onBlockEventReceived")
    private boolean palettized$trackMoves(World world, int x, int y, int z, int event, int side,
        Operation<Boolean> original) {
        PistonMoves moves = PistonMoves.begin();
        try {
            return original.call(world, x, y, z, event, side);
        } finally {
            PistonMoves.end(moves);
        }
    }
}
