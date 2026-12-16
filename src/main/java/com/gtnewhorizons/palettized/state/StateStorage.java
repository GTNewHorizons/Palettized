package com.gtnewhorizons.palettized.state;

import java.util.Arrays;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.api.blockstate.IBlockStateStorage;

/**
 * Numbers GTNHLib's block states for the palettes of sections. Class initialization registers the storage with
 * {@link BlockStates}.
 *
 * <p>
 * State IDs count up from 0 in the order of {@link #addState} calls, so {@link BlockStates#AIR} has the ID 0. The IDs
 * of other states can differ between game sessions, and between the client and the server.
 */
public final class StateStorage implements IBlockStateStorage {

    public static final int MAX_BLOCK_ID = 0xFFFFFF;

    private static final int INITIAL_STATE_CAPACITY = 1024;
    private static final StateStorage INSTANCE = new StateStorage();
    // addState() writes the array before it returns the ID, so a thread with a state's ID reads an array with the state
    private static volatile BlockState[] states = new BlockState[INITIAL_STATE_CAPACITY];
    // code writes the count under the lock of BlockStates
    private static volatile int stateCount;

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
}
