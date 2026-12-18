package com.gtnewhorizons.palettized.mixins.early.forge;

import javax.annotation.Nullable;

import net.minecraft.world.World;
import net.minecraftforge.common.util.BlockSnapshot;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;

/** Restores the saved values of a block when a mod cancels a placement. */
@Mixin(value = BlockSnapshot.class, remap = false)
public abstract class MixinBlockSnapshot {

    @Shadow
    public transient World world;

    // null for a block without saved properties. `BlockSnapshot` is serializable, and `BlockState` isn't
    @Unique
    @Nullable
    private transient BlockState palettized$savedState;

    // a caller can pass a block that isn't at the position
    @Inject(
        method = { "<init>(Lnet/minecraft/world/World;IIILnet/minecraft/block/Block;I)V",
            "<init>(Lnet/minecraft/world/World;IIILnet/minecraft/block/Block;ILnet/minecraft/nbt/NBTTagCompound;)V" },
        at = @At("RETURN"))
    private void palettized$keepState(CallbackInfo callback) {
        BlockSnapshot snapshot = (BlockSnapshot) (Object) this;
        BlockState state = BlockStates.getState(world, snapshot.x, snapshot.y, snapshot.z);
        boolean isSnapshotState = state.getBlock() == snapshot.replacedBlock && state.getMetadata() == snapshot.meta;
        if (isSnapshotState && state.getDefinition()
            .hasSavedProperties()) {
            palettized$savedState = state;
        }
    }

    @Inject(method = "restore(ZZ)Z", at = @At("RETURN"))
    private void palettized$restoreState(boolean force, boolean applyPhysics,
        CallbackInfoReturnable<Boolean> callback) {
        BlockSnapshot snapshot = (BlockSnapshot) (Object) this;
        palettized$setSavedState(callback, world, snapshot.x, snapshot.y, snapshot.z, applyPhysics);
    }

    @Inject(method = "restoreToLocation(Lnet/minecraft/world/World;IIIZZ)Z", at = @At("RETURN"))
    private void palettized$restoreStateToLocation(World target, int x, int y, int z, boolean force,
        boolean applyPhysics, CallbackInfoReturnable<Boolean> callback) {
        palettized$setSavedState(callback, target, x, y, z, applyPhysics);
    }

    // Forge restores the block with the default saved values. Set the saved values after that
    @Unique
    private void palettized$setSavedState(CallbackInfoReturnable<Boolean> callback, World target, int x, int y, int z,
        boolean applyPhysics) {
        final int NOTIFY_NEIGHBORS = 1;
        final int SEND_TO_CLIENTS = 2;
        if (palettized$savedState != null && callback.getReturnValueZ()) {
            int flags = applyPhysics ? NOTIFY_NEIGHBORS | SEND_TO_CLIENTS : SEND_TO_CLIENTS;
            BlockStates.setState(target, x, y, z, palettized$savedState, flags);
        }
    }
}
