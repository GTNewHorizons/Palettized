package com.gtnewhorizons.palettized.state;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

/**
 * A block with one metadata value. Each entry of a section is a state. {@link BlockStates} creates one state for each
 * pair of block and metadata, so two states with the same block and metadata are the same object.
 *
 * <p>
 * A block ID that no registered block has gets a state too. The state reads as {@link Blocks#air}, and keeps the
 * block ID for saves.
 */
public final class BlockState {

    private static final int REGISTERED = -1;

    private final Block block;
    // the block ID of a state whose block ID no registered block has, or REGISTERED
    private final int unregisteredBlockId;
    private final int metadata;
    private final int id;

    BlockState(Block block, int unregisteredBlockId, int metadata, int id) {
        this.block = block;
        this.unregisteredBlockId = unregisteredBlockId;
        this.metadata = metadata;
        this.id = id;
    }

    static BlockState createRegisteredState(Block block, int metadata, int id) {
        return new BlockState(block, REGISTERED, metadata, id);
    }

    static BlockState createUnregisteredState(int blockId, int metadata, int id) {
        return new BlockState(Blocks.air, blockId, metadata, id);
    }

    public Block getBlock() {
        return block;
    }

    /** Returns the block ID in FML's ID map of the loaded world. */
    public int getBlockId() {
        return unregisteredBlockId == REGISTERED ? Block.getIdFromBlock(block) : unregisteredBlockId;
    }

    public boolean isRegistered() {
        return unregisteredBlockId == REGISTERED;
    }

    public int getMetadata() {
        return metadata;
    }

    /** Returns the ID of this state in this game session. Saves and packets store the block ID and metadata. */
    public int getId() {
        return id;
    }

    @Override
    public String toString() {
        return (isRegistered() ? Block.blockRegistry.getNameForObject(block) : "unregistered:" + unregisteredBlockId)
            + "@"
            + metadata;
    }
}
