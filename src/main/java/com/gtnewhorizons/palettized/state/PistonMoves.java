package com.gtnewhorizons.palettized.state;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.Facing;
import net.minecraft.world.World;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.api.blockstate.PropertyDefinition;
import com.gtnewhorizon.gtnhlib.api.blockstate.SavedProperty;

/**
 * Keeps the saved values of a block while a piston moves the block. {@link TileEntityPiston} stores the block and the
 * metadata, and {@link PalettizedPiston} adds the state.
 */
public final class PistonMoves {

    private static final String SAVED_VALUES_TAG = "palettizedSavedValues";
    // the piston event of this thread. The client thread and the integrated server thread run piston events at once
    private static final ThreadLocal<PistonMoves> ACTIVE = new ThreadLocal<>();

    // Et Futurum's pistons overwrite a block with the block behind it before they create the tile entity of the
    // overwritten block. The states of overwritten blocks wait here until the event ends
    private final Map<ChunkCoordinates, BlockState> overwrittenStates = new HashMap<>();

    private PistonMoves() {}

    /** Starts tracking a piston event, and returns null when an event of this thread tracks moves already. */
    @Nullable
    public static PistonMoves begin() {
        if (ACTIVE.get() != null) {
            return null;
        }
        PistonMoves moves = new PistonMoves();
        ACTIVE.set(moves);
        return moves;
    }

    public static void end(@Nullable PistonMoves moves) {
        if (moves != null) {
            ACTIVE.remove();
        }
    }

    /** Keeps {@code state} for a moving block that overwrites the state at a position of a piston event. */
    public static void keepOverwrittenState(int x, int y, int z, BlockState state) {
        if (!state.getDefinition()
            .hasSavedProperties()) {
            return;
        }
        PistonMoves moves = ACTIVE.get();
        if (moves != null) {
            moves.overwrittenStates.put(new ChunkCoordinates(x, y, z), state);
        }
    }

    /**
     * During a piston event, gives {@code piston} the state at the source position of the move, if that state has saved
     * properties and has the block and the metadata that {@code piston} stores.
     */
    public static void attachMovedState(World world, int x, int y, int z, TileEntityPiston piston) {
        PistonMoves moves = ACTIVE.get();
        int orientation = piston.getPistonOrientation();
        if (moves == null || orientation < 0 || orientation >= Facing.oppositeSide.length) {
            return;
        }
        int direction = piston.isExtending() ? orientation : Facing.oppositeSide[orientation];
        int sourceX = x - Facing.offsetsXForSide[direction];
        int sourceY = y - Facing.offsetsYForSide[direction];
        int sourceZ = z - Facing.offsetsZForSide[direction];
        BlockState state = moves.overwrittenStates.remove(new ChunkCoordinates(sourceX, sourceY, sourceZ));
        if (state == null) {
            state = BlockStates.getState(world, sourceX, sourceY, sourceZ);
        }
        boolean isMovedBlock = state.getBlock() == piston.getStoredBlockID()
            && state.getMetadata() == piston.getBlockMetadata();
        if (isMovedBlock && state.getDefinition()
            .hasSavedProperties()) {
            ((PalettizedPiston) piston).palettized$setMovedState(state);
        }
    }

    /** Writes the saved values of {@code state} by name, beside the block ID and metadata of the moving block. */
    public static void writeSavedValues(BlockState state, NBTTagCompound compound) {
        PropertyDefinition definition = state.getDefinition();
        if (!definition.hasSavedProperties()) {
            return;
        }
        NBTTagCompound tag = new NBTTagCompound();
        for (SavedProperty<?> property : definition.getSavedProperties()) {
            tag.setString(property.getName(), state.getValueName(property));
        }
        compound.setTag(SAVED_VALUES_TAG, tag);
    }

    /**
     * Returns the state of the moving block with the saved values that {@link #writeSavedValues} wrote, or null when
     * the compound doesn't have saved values.
     */
    @Nullable
    public static BlockState readSavedValues(NBTTagCompound compound, Block block, int metadata) {
        final int COMPOUND_TAG = 10;
        if (!compound.hasKey(SAVED_VALUES_TAG, COMPOUND_TAG)) {
            return null;
        }
        NBTTagCompound tag = compound.getCompoundTag(SAVED_VALUES_TAG);
        Map<String, String> savedValueNames = new HashMap<>();
        for (Object name : tag.func_150296_c()) {
            savedValueNames.put((String) name, tag.getString((String) name));
        }
        BlockState state = BlockStates.getState(Block.getIdFromBlock(block), metadata, savedValueNames);
        return state.getDefinition()
            .hasSavedProperties() ? state : null;
    }
}
