package com.armisael.palettized.state;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.armisael.palettized.section.PalettizedSection;
import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.api.blockstate.IBlockStateStorage;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/**
 * {@code StateStorage} is Palettized's {@link IBlockStateStorage}. It gives each {@link BlockState} the ID that the
 * palettes of sections store, and reads and writes the {@code BlockState} of a position in a world. Class
 * initialization registers the storage with {@link BlockStates}.
 *
 * <p>
 * State IDs count up from 0 in the order of {@link #addState} calls, so {@link BlockStates#AIR} has the ID 0. The IDs
 * of other states can differ between game sessions, and between the client and the server.
 */
public final class StateStorage implements IBlockStateStorage {

    public static final int MAX_BLOCK_ID = 0xFFFFFF;
    public static final int MAX_METADATA = BlockStates.MAX_METADATA;

    private static final int INITIAL_STATE_CAPACITY = 1024;
    private static final StateStorage INSTANCE = new StateStorage();
    // addState() writes the array before it returns the ID, so a thread with a state's ID reads an array with the state
    private static volatile BlockState[] states = new BlockState[INITIAL_STATE_CAPACITY];
    // code writes the count under the lock of BlockStates
    private static volatile int stateCount;
    // the change of the setBlockWithState() call that runs on this thread, until the chunk takes the state
    private static final ThreadLocal<PendingChange> PENDING_CHANGE = new ThreadLocal<>();

    // a read of AIR initializes this class first, so AIR has a storage ID
    public static final BlockState AIR;

    // below the fields that addState() writes, so their initializers run first
    static {
        BlockStates.registerStorage(INSTANCE);
        AIR = BlockStates.AIR;
    }

    private StateStorage() {}

    /** Loads the class. */
    public static void register() {}

    /** Returns the state whose {@link BlockState#getStorageId} is {@code id}. */
    public static BlockState getStateById(int id) {
        return states[id];
    }

    public static int getStateCount() {
        return stateCount;
    }

    // callers hold the lock of BlockStates
    @Override
    public int addState(BlockState state) {
        BlockState[] grown = states;
        if (stateCount == grown.length) {
            grown = Arrays.copyOf(grown, grown.length * 2);
        }
        grown[stateCount] = state;
        states = grown;
        return stateCount++;
    }

    @Override
    public BlockState getState(World world, int x, int y, int z) {
        ExtendedBlockStorage section = findSection(world, x, y, z);
        return section != null ? ((PalettizedSection) section).palettized$getState(x & 15, y & 15, z & 15) : AIR;
    }

    @Override
    public boolean setState(World world, int x, int y, int z, BlockState state, int flags) {
        BlockState oldState = getState(world, x, y, z);
        if (oldState == state) {
            return false;
        }
        Block block = state.getBlock();
        int metadata = state.getMetadata();
        if (oldState.getBlock() != block) {
            return setBlockWithState(x, y, z, state, () -> world.setBlock(x, y, z, block, metadata, flags));
        }
        ExtendedBlockStorage section = findSection(world, x, y, z);
        // the state of an unregistered block ID reads as air, so a position without a section gets here too
        if (section == null) {
            return false;
        }

        // a metadata change keeps the saved values, so set them first. Neighbors then read the whole new state
        ((PalettizedSection) section)
            .palettized$setState(x & 15, y & 15, z & 15, state.withMetadata(oldState.getMetadata()));
        Chunk chunk = world.getChunkFromBlockCoords(x, z);
        chunk.setChunkModified();
        if (oldState.getMetadata() != metadata) {
            return world.setBlockMetadataWithNotify(x, y, z, metadata, flags);
        }
        world.markAndNotifyBlock(x, y, z, chunk, block, block, flags);
        return true;
    }

    @Override
    public PalettizedArray<BlockState> getSectionStates(ExtendedBlockStorage section) {
        return ((PalettizedSection) section).palettized$getStates();
    }

    @Nullable
    private static ExtendedBlockStorage findSection(World world, int x, int y, int z) {
        // the limits of World.getBlock()
        final int MAX_COORDINATE = 30_000_000;
        final int WORLD_HEIGHT = 256;
        boolean isInWorld = x >= -MAX_COORDINATE && x < MAX_COORDINATE
            && z >= -MAX_COORDINATE
            && z < MAX_COORDINATE
            && y >= 0
            && y < WORLD_HEIGHT;
        return isInWorld ? world.getChunkFromBlockCoords(x, z)
            .getBlockStorageArray()[y >> 4] : null;
    }

    /**
     * Runs {@code setBlock}, a {@code World.setBlock()} call at the position with the block and metadata of
     * {@code state}, so the call writes the saved values of {@code state} too.
     */
    public static boolean setBlockWithState(int x, int y, int z, BlockState state, BooleanSupplier setBlock) {
        // a block's callback can set another state before the chunk takes the state of the outer call
        PendingChange outerChange = PENDING_CHANGE.get();
        PENDING_CHANGE.set(new PendingChange(x, y, z, state));
        try {
            return setBlock.getAsBoolean();
        } finally {
            PENDING_CHANGE.set(outerChange);
        }
    }

    /**
     * Returns the state of the running {@link #setBlockWithState} call when the call is for this position, and the
     * state has {@code block} and {@code metadata}. Otherwise, and after one call returned the state, returns null.
     */
    @Nullable
    public static BlockState takePendingState(int x, int y, int z, Block block, int metadata) {
        PendingChange pending = PENDING_CHANGE.get();
        boolean isTaken = pending != null && pending.x() == x
            && pending.y() == y
            && pending.z() == z
            && pending.state()
                .getBlock() == block
            && pending.state()
                .getMetadata() == metadata;
        if (!isTaken) {
            return null;
        }
        PENDING_CHANGE.set(null);
        return pending.state();
    }

    @Desugar
    private record PendingChange(int x, int y, int z, BlockState state) {}
}
