package com.gtnewhorizons.palettized.state;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.block.Block;

/**
 * Creates and finds the {@link BlockState} of each block and metadata. A state is created on the first request, and
 * stays until the game closes. {@link #AIR} has the state ID 0.
 *
 * <p>
 * State IDs count up from 0 in creation order, so the ID of a state differs between game sessions, and between the
 * client and the server. Saves and packets write each state's block ID and metadata through
 * {@link com.gtnewhorizons.palettized.section.StateCodec}.
 *
 * <p>
 * Any thread may call these methods. Chunks load on Forge's chunk I/O thread, the server thread and the client thread.
 */
public final class BlockStates {

    public static final int MAX_BLOCK_ID = 0xFFFFFF;
    public static final int MAX_METADATA = 0xFFFF;

    private static final int INITIAL_STATE_CAPACITY = 1024;
    private static final int MIN_STATES_PER_BLOCK = 16;
    private static final Object LOCK = new Object();
    // the states of the game session. Blocks outlive each world, so every world shares the states. Code writes the
    // array under LOCK, and a thread that reads a state ID from a palette reads an array with the state
    private static volatile BlockState[] states = new BlockState[INITIAL_STATE_CAPACITY];
    // code writes the count under LOCK
    private static volatile int stateCount;
    // the states of block IDs that no registered block has. Code reads and writes the map under LOCK
    private static final Map<Long, BlockState> UNREGISTERED_STATES = new HashMap<>();

    // below the fields that getState() reads during class initialization
    public static final BlockState AIR = getState(0, 0);

    private BlockStates() {}

    /** Returns the state with ID {@code id}, which an earlier call of this class returned. */
    public static BlockState getStateById(int id) {
        return states[id];
    }

    /**
     * Returns the state of the block with {@code blockId} in FML's ID map, with {@code metadata}. A block ID that no
     * registered block has gets a state that reads as air.
     */
    public static BlockState getState(int blockId, int metadata) {
        Block block = Block.getBlockById(blockId);
        // FML's registry returns air for a block ID without a block
        if (Block.getIdFromBlock(block) == blockId) {
            BlockState found = findState(block, metadata);
            return found != null ? found : internRegisteredState(block, metadata);
        }
        synchronized (LOCK) {
            Long key = (long) blockId << Integer.SIZE | metadata;
            BlockState state = UNREGISTERED_STATES.get(key);
            if (state == null) {
                state = BlockState.createUnregisteredState(blockId, metadata, stateCount);
                publish(state);
                UNREGISTERED_STATES.put(key, state);
            }
            return state;
        }
    }

    /** Returns the state of a registered {@code block} with {@code metadata}, or null before the state exists. */
    @Nullable
    public static BlockState findState(Block block, int metadata) {
        BlockState[] blockStates = ((BlockStateHolder) block).palettized$getStates();
        return blockStates != null && metadata < blockStates.length ? blockStates[metadata] : null;
    }

    /** Returns the state of the block of {@code state} with {@code metadata}. */
    public static BlockState getStateWithMetadata(BlockState state, int metadata) {
        if (!state.isRegistered()) {
            return getState(state.getBlockId(), metadata);
        }
        BlockState found = findState(state.getBlock(), metadata);
        return found != null ? found : internRegisteredState(state.getBlock(), metadata);
    }

    public static int getStateCount() {
        return stateCount;
    }

    private static BlockState internRegisteredState(Block block, int metadata) {
        synchronized (LOCK) {
            BlockState found = findState(block, metadata);
            if (found != null) {
                return found;
            }
            BlockState state = BlockState.createRegisteredState(block, metadata, stateCount);
            publish(state);
            BlockStateHolder holder = (BlockStateHolder) block;
            BlockState[] blockStates = holder.palettized$getStates();
            if (blockStates == null || metadata >= blockStates.length) {
                int length = blockStates == null ? MIN_STATES_PER_BLOCK : blockStates.length * 2;
                length = Math.min(Math.max(length, metadata + 1), MAX_METADATA + 1);
                blockStates = blockStates == null ? new BlockState[length] : Arrays.copyOf(blockStates, length);
                blockStates[metadata] = state;
                holder.palettized$setStates(blockStates);
            } else {
                // the fields of a state are final, so a reader on another thread sees a whole state, or null and then
                // the lock
                blockStates[metadata] = state;
            }
            return state;
        }
    }

    // callers hold LOCK
    private static void publish(BlockState state) {
        BlockState[] grown = states;
        if (stateCount == grown.length) {
            grown = Arrays.copyOf(grown, grown.length * 2);
        }
        grown[stateCount] = state;
        states = grown;
        stateCount++;
    }
}
