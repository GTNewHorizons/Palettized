package com.armisael.palettized.mixins.early.minecraft;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.armisael.palettized.section.EndlessIdsFormat;
import com.armisael.palettized.section.IPalettizedSection;
import com.armisael.palettized.section.LightLayer;
import com.armisael.palettized.section.SectionLight;
import com.armisael.palettized.section.Terrain;
import com.armisael.palettized.state.StateStorage;
import com.falsepattern.endlessids.Hooks;
import com.falsepattern.endlessids.mixin.helpers.SubChunkBlockHook;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/**
 * Stores the blocks and metadata of a section in one palette of states in place of EndlessIDs' arrays. The priority
 * puts this mixin after EndlessIDs' mixin of the class, so these methods replace the methods of the same name that
 * EndlessIDs adds.
 */
@Mixin(value = ExtendedBlockStorage.class, priority = 2000)
public abstract class MixinExtendedBlockStorage implements IPalettizedSection, SubChunkBlockHook {

    // set() returns a copy for a value that a one-value array doesn't have, so a one-value array doesn't change. New
    // sections and sections of only air share this array until a set() of another state or a load replaces the
    // section's array
    @Unique
    private static final PalettizedArray<BlockState> palettized$AIR = new PalettizedArray<>(
        SIZE,
        StateStorage.AIR.getStorageId(),
        StateStorage::getStateById);

    @Shadow
    private int blockRefCount;
    @Shadow
    private int tickRefCount;
    @Shadow
    private byte[] blockLSBArray;
    @Shadow
    private NibbleArray blockMetadataArray;
    @Shadow
    private NibbleArray blocklightArray;
    @Shadow
    private NibbleArray skylightArray;

    // PalettizedArray fills the words of a new array after the array's final fields freeze. The volatile store
    // publishes the words to other threads
    @Unique
    private volatile PalettizedArray<BlockState> palettized$states;
    // true after a change to detect which chunks to try narrowing
    @Unique
    private boolean palettized$changed;
    // true while a save can read the array of the states. The next write replaces the array with a copy first
    @Unique
    private boolean palettized$statesShared;
    // each light layer is an array, or one value while the array is null. A reader reads the array first, and a
    // narrowing stores the value before it drops the array
    @Unique
    private volatile NibbleArray palettized$blockLightArray;
    @Unique
    private volatile int palettized$blockLight;
    @Unique
    private volatile NibbleArray palettized$skyLightArray;
    @Unique
    private volatile int palettized$skyLight;
    // true while a save can read the array of the layer
    @Unique
    private boolean palettized$blockLightShared;
    @Unique
    private boolean palettized$skyLightShared;
    // true while other code can have the array of the layer. A write of that code can't replace the array with a copy
    // first, so a save gets a copy
    @Unique
    private boolean palettized$blockLightExposed;
    @Unique
    private boolean palettized$skyLightExposed;

    @Inject(method = "<init>(IZ)V", at = @At("RETURN"))
    private void palettized$replaceArrays(CallbackInfo ci) {
        palettized$states = palettized$AIR;
        blockLSBArray = null;
        blockMetadataArray = null;
        // vanilla's new arrays are all 0, and a section of a world without sky has no sky array
        palettized$skyLight = skylightArray != null ? 0 : SectionLight.NO_SKY;
        blocklightArray = null;
        skylightArray = null;
    }

    @Override
    public PalettizedArray<BlockState> palettized$getStates() {
        return palettized$states;
    }

    @Override
    public Terrain<BlockState> palettized$takeSnapshot() {
        palettized$narrowStates();
        palettized$narrowLight();
        palettized$statesShared = palettized$states != palettized$AIR;
        byte[] blockLight = palettized$getLightBytes(LightLayer.BLOCK);
        if (palettized$blockLightExposed) {
            blockLight = blockLight.clone();
        } else {
            palettized$blockLightShared = palettized$blockLightArray != null;
        }
        byte[] skyLight = palettized$getLightBytes(LightLayer.SKY);
        if (palettized$skyLightExposed && skyLight != null) {
            skyLight = skyLight.clone();
        } else {
            palettized$skyLightShared = palettized$skyLightArray != null;
        }
        return new Terrain<>(palettized$states, blockLight, skyLight);
    }

    // drops the array of each light layer whose entries all have one value
    @Unique
    private void palettized$narrowLight() {
        NibbleArray blockLightArray = palettized$blockLightArray;
        int blockLight = blockLightArray != null ? SectionLight.findSingleValue(blockLightArray.data) : -1;
        if (blockLight >= 0) {
            palettized$blockLight = blockLight;
            palettized$storeBlockLightArray(null);
        }
        NibbleArray skyLightArray = palettized$skyLightArray;
        int skyLight = skyLightArray != null ? SectionLight.findSingleValue(skyLightArray.data) : -1;
        if (skyLight >= 0) {
            palettized$skyLight = skyLight;
            palettized$storeSkyLightArray(null);
        }
    }

    @Unique
    private void palettized$storeBlockLightArray(@Nullable NibbleArray array) {
        palettized$blockLightArray = array;
        palettized$blockLightShared = false;
        palettized$blockLightExposed = false;
    }

    @Unique
    private void palettized$storeSkyLightArray(@Nullable NibbleArray array) {
        palettized$skyLightArray = array;
        palettized$skyLightShared = false;
        palettized$skyLightExposed = false;
    }

    /** Returns the array of the block light for a write. */
    @Unique
    private NibbleArray palettized$prepareBlockLightArray() {
        NibbleArray array = palettized$blockLightArray;
        if (array == null) {
            array = SectionLight.expand(palettized$blockLight);
            palettized$storeBlockLightArray(array);
        } else if (palettized$blockLightShared) {
            array = SectionLight.copy(array);
            palettized$storeBlockLightArray(array);
        }
        return array;
    }

    /** Returns the array of the skylight for a write, or null in a section of a world without sky. */
    @Unique
    @Nullable
    private NibbleArray palettized$prepareSkyLightArray() {
        NibbleArray array = palettized$skyLightArray;
        if (array == null) {
            int skyLight = palettized$skyLight;
            if (skyLight == SectionLight.NO_SKY) {
                return null;
            }
            array = SectionLight.expand(skyLight);
            palettized$storeSkyLightArray(array);
        } else if (palettized$skyLightShared) {
            array = SectionLight.copy(array);
            palettized$storeSkyLightArray(array);
        }
        return array;
    }

    @Nullable
    @Override
    public byte[] palettized$getLightBytes(LightLayer layer) {
        if (layer == LightLayer.BLOCK) {
            NibbleArray array = palettized$blockLightArray;
            return array != null ? array.data : SectionLight.getFilledBytes(palettized$blockLight);
        }
        NibbleArray array = palettized$skyLightArray;
        if (array != null) {
            return array.data;
        }
        return palettized$skyLight != SectionLight.NO_SKY ? SectionLight.getFilledBytes(palettized$skyLight) : null;
    }

    @Override
    public void palettized$setLightBytes(LightLayer layer, byte[] lightBytes) {
        int value = SectionLight.findSingleValue(lightBytes);
        NibbleArray array = value < 0 ? new NibbleArray(lightBytes, 4) : null;
        if (layer == LightLayer.BLOCK) {
            if (value >= 0) {
                palettized$blockLight = value;
            }
            palettized$storeBlockLightArray(array);
        } else {
            if (value >= 0) {
                palettized$skyLight = value;
            }
            palettized$storeSkyLightArray(array);
        }
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array
     */
    @Overwrite
    public int getExtBlocklightValue(int x, int y, int z) {
        NibbleArray array = palettized$blockLightArray;
        return array != null ? array.get(x, y, z) : palettized$blockLight;
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array
     */
    @Overwrite
    public void setExtBlocklightValue(int x, int y, int z, int value) {
        if (palettized$blockLightArray != null || value != palettized$blockLight) {
            palettized$prepareBlockLightArray().set(x, y, z, value);
        }
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array. Mods write into the array, so the array stays the
     *         layer's storage until a narrowing
     */
    @Overwrite
    public NibbleArray getBlocklightArray() {
        NibbleArray array = palettized$prepareBlockLightArray();
        palettized$blockLightExposed = true;
        return array;
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array
     */
    @Overwrite
    public void setBlocklightArray(NibbleArray array) {
        palettized$storeBlockLightArray(array);
        palettized$blockLightExposed = true;
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array
     */
    @Overwrite
    public int getExtSkylightValue(int x, int y, int z) {
        NibbleArray array = palettized$skyLightArray;
        if (array != null) {
            return array.get(x, y, z);
        }
        return palettized$skyLight != SectionLight.NO_SKY ? palettized$skyLight : 0;
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array
     */
    @Overwrite
    public void setExtSkylightValue(int x, int y, int z, int value) {
        boolean hasSky = palettized$skyLight != SectionLight.NO_SKY;
        if (palettized$skyLightArray != null || (hasSky && value != palettized$skyLight)) {
            palettized$prepareSkyLightArray().set(x, y, z, value);
        }
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array
     */
    @Overwrite
    public NibbleArray getSkylightArray() {
        NibbleArray array = palettized$prepareSkyLightArray();
        palettized$skyLightExposed = true;
        return array;
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array. A null array marks a section of a world without sky
     */
    @Overwrite
    public void setSkylightArray(NibbleArray array) {
        if (array == null) {
            palettized$skyLight = SectionLight.NO_SKY;
        }
        palettized$storeSkyLightArray(array);
        palettized$skyLightExposed = true;
    }

    /**
     * @author Palettized
     * @reason A light layer of one value doesn't have an array. ArchaicFix's Phosphor rule stays. A section of only
     *         air isn't empty unless its light is full sky light and no block light, so packets send it
     */
    @Overwrite
    public boolean isEmpty() {
        final int FULL_SKY_LIGHT = 15;
        boolean darkBlockLight = palettized$blockLightArray == null && palettized$blockLight == 0;
        boolean fullSkyLight = palettized$skyLightArray == null
            && (palettized$skyLight == FULL_SKY_LIGHT || palettized$skyLight == SectionLight.NO_SKY);
        return blockRefCount == 0 && darkBlockLight && fullSkyLight;
    }

    @Override
    public void palettized$setStates(PalettizedArray<BlockState> states) {
        palettized$states = states;
        palettized$statesShared = false;
        palettized$changed = false;
        palettized$recountBlocks();
    }

    @Unique
    private void palettized$recountBlocks() {
        if (palettized$states.getPaletteSize() > 0) {
            palettized$countBlocksByPalette();
        } else {
            palettized$countEveryBlock();
        }
        if (blockRefCount == 0) {
            PalettizedArray<BlockState> narrowed = palettized$states.narrow();
            // the state of an unregistered block ID counts as air
            boolean isOnlyAir = narrowed.getPaletteSize() == 1 && narrowed.getPaletteObject(0) == StateStorage.AIR;
            palettized$states = isOnlyAir ? palettized$AIR : narrowed;
        }
    }

    // only the entries of states that are air or tick randomly are counted. When more than `MAX_SINGLE_STATE_PASSES` of
    // the section's states are air or tick randomly, one pass over every entry counts all states at once. Otherwise
    // each such state gets its own pass over the words. A damaged save can have an entry with an index past the
    // palette. Such an entry reads as air and counts as a block
    @Unique
    private void palettized$countBlocksByPalette() {
        final int MAX_SINGLE_STATE_PASSES = 2;
        PalettizedArray<BlockState> states = palettized$states;
        int countedStates = 0;
        for (int i = 0; i < states.getPaletteSize(); i++) {
            Block block = states.getPaletteObject(i)
                .getBlock();
            if (block == Blocks.air || block.getTickRandomly()) {
                countedStates++;
            }
        }
        int[] counts = null;
        if (countedStates > MAX_SINGLE_STATE_PASSES) {
            counts = states.countEntriesPerIndex();
        }
        int airBlocks = 0;
        int tickingBlocks = 0;
        for (int i = 0; i < states.getPaletteSize(); i++) {
            Block block = states.getPaletteObject(i)
                .getBlock();
            boolean isAir = block == Blocks.air;
            if (isAir || block.getTickRandomly()) {
                int entries = counts != null ? counts[i] : states.countEntriesWithIndex(i);
                if (isAir) {
                    airBlocks += entries;
                } else {
                    tickingBlocks += entries;
                }
            }
        }
        blockRefCount = SIZE - airBlocks;
        tickRefCount = tickingBlocks;
    }

    @Unique
    private void palettized$countEveryBlock() {
        int blocks = 0;
        int tickingBlocks = 0;
        for (int i = 0; i < SIZE; i++) {
            Block block = palettized$getState(i).getBlock();
            if (block != Blocks.air) {
                blocks++;
                if (block.getTickRandomly()) {
                    tickingBlocks++;
                }
            }
        }
        blockRefCount = blocks;
        tickRefCount = tickingBlocks;
    }

    // drops the states that no block has, and stores the indices in the fewest bits
    @Unique
    private void palettized$narrowStates() {
        if (!palettized$changed) {
            return;
        }
        palettized$changed = false;
        PalettizedArray<BlockState> narrowed = palettized$states.narrow();
        if (narrowed != palettized$states) {
            palettized$states = narrowed;
            palettized$statesShared = false;
        }
    }

    // vanilla's method counts the blocks after a load reads the arrays. `palettized$setStates()` counts the blocks of
    // new states, and the setters of a block update the counts
    @Inject(method = "removeInvalidBlocks", at = @At("HEAD"), cancellable = true)
    private void palettized$keepCounts(CallbackInfo ci) {
        ci.cancel();
    }

    @Unique
    private BlockState palettized$getState(int index) {
        return palettized$states.getObject(index);
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public Block getBlockByExtId(int x, int y, int z) {
        return palettized$getState(palettized$computeIndex(x, y, z)).getBlock();
    }

    @Unique
    private static int palettized$computeIndex(int x, int y, int z) {
        return y << 8 | z << 4 | x;
    }

    /**
     * Keeps the metadata of the entry, and updates the block counts.
     *
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void func_150818_a(int x, int y, int z, Block newBlock) {
        int index = palettized$computeIndex(x, y, z);
        BlockState oldState = palettized$getState(index);
        palettized$replaceBlock(index, oldState, newBlock, oldState.getMetadata());
    }

    @Override
    public void palettized$setBlockState(int x, int y, int z, Block block, int metadata) {
        int index = palettized$computeIndex(x, y, z);
        palettized$replaceBlock(index, palettized$getState(index), block, palettized$maskMetadata(metadata));
    }

    @Override
    public BlockState palettized$getState(int x, int y, int z) {
        return palettized$getState(palettized$computeIndex(x, y, z));
    }

    @Override
    public void palettized$setState(int x, int y, int z, BlockState state) {
        int index = palettized$computeIndex(x, y, z);
        palettized$replaceState(index, palettized$getState(index), state);
    }

    // vanilla's Chunk constructor passes metadata bytes as ints, so a byte of 128 or more arrives negative. Vanilla's
    // NibbleArray keeps the low 4 bits of a negative value, and EndlessIDs does too in a section without its wider
    // metadata arrays
    @Unique
    private static int palettized$maskMetadata(int metadata) {
        final int NIBBLE_MASK = 0xF;
        return metadata < 0 ? metadata & NIBBLE_MASK : metadata & StateStorage.MAX_METADATA;
    }

    @Unique
    private void palettized$replaceBlock(int index, BlockState oldState, Block block, int metadata) {
        palettized$replaceState(index, oldState, palettized$findState(block, metadata, oldState.getBlock()));
    }

    @Unique
    private static BlockState palettized$findState(Block block, int metadata, Block oldBlock) {
        BlockState found = BlockStates.findState(block, metadata);
        if (found != null) {
            return found;
        }
        // throws, or returns the block ID of the old block, by EndlessIDs' catchUnregisteredBlocks setting
        int blockId = Hooks.getIdFromBlockWithCheck(block, oldBlock);
        return BlockStates.getState(blockId, metadata);
    }

    @Unique
    private void palettized$replaceState(int index, BlockState oldState, BlockState newState) {
        Block oldBlock = oldState.getBlock();
        if (oldBlock != Blocks.air) {
            --blockRefCount;
            if (oldBlock.getTickRandomly()) {
                --tickRefCount;
            }
        }
        Block newBlock = newState.getBlock();
        if (newBlock != Blocks.air) {
            ++blockRefCount;
            if (newBlock.getTickRandomly()) {
                ++tickRefCount;
            }
        }
        palettized$putState(index, newState);
        // a wrong `blockRefCount` would replace the section's blocks with air. A recount checks a count of 0 first
        if (oldBlock != Blocks.air && blockRefCount == 0) {
            palettized$recountBlocks();
        }
    }

    @Unique
    private void palettized$putState(int index, BlockState state) {
        palettized$changed = true;
        if (palettized$statesShared) {
            palettized$states = palettized$states.copy();
            palettized$statesShared = false;
        }
        PalettizedArray<BlockState> updated = palettized$states.set(index, state.getStorageId());
        // a volatile store costs a fence, and set() usually returns the same array
        if (updated != palettized$states) {
            palettized$states = updated;
        }
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public int getExtBlockMetadata(int x, int y, int z) {
        return palettized$getState(palettized$computeIndex(x, y, z)).getMetadata();
    }

    /**
     * @author Palettized
     * @reason The state palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void setExtBlockMetadata(int x, int y, int z, int metadata) {
        int index = palettized$computeIndex(x, y, z);
        BlockState oldState = palettized$getState(index);
        int newMetadata = palettized$maskMetadata(metadata);
        if (oldState.getMetadata() != newMetadata) {
            palettized$putState(index, oldState.withMetadata(newMetadata));
        }
    }

    // other mods call EndlessIDs' block access. `removeInvalidBlocks()` doesn't recount, so `eid$setID()` updates the
    // block counts

    @Override
    public int eid$getID(int x, int y, int z) {
        return palettized$getState(palettized$computeIndex(x, y, z)).getBlockId();
    }

    @Override
    public void eid$setID(int x, int y, int z, int id) {
        int index = palettized$computeIndex(x, y, z);
        BlockState oldState = palettized$getState(index);
        palettized$replaceState(
            index,
            oldState,
            BlockStates.getState(id & StateStorage.MAX_BLOCK_ID, oldState.getMetadata()));
    }

    @Override
    public int eid$getMetadata(int x, int y, int z) {
        return getExtBlockMetadata(x, y, z);
    }

    @Override
    public void eid$setMetadata(int x, int y, int z, int metadata) {
        setExtBlockMetadata(x, y, z, metadata);
    }

    @Override
    public int eid$getBlockMask() {
        return EndlessIdsFormat.BLOCK_IDS.computeFlag(palettized$states);
    }

    @Override
    public int eid$getMetadataMask() {
        return EndlessIdsFormat.METADATA.computeFlag(palettized$states);
    }

    // EndlessIDs' arrays, as copies. A write to a copy doesn't reach the palette

    @Override
    public byte[] eid$getB1() {
        return EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$states, 0);
    }

    @Override
    public NibbleArray eid$getB2Low() {
        return palettized$wrapNibbles(EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$states, 1));
    }

    @Override
    public NibbleArray eid$getB2High() {
        return palettized$wrapNibbles(EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$states, 2));
    }

    @Override
    public byte[] eid$getB3() {
        return EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$states, 3);
    }

    @Override
    public NibbleArray eid$getM1Low() {
        return palettized$wrapNibbles(EndlessIdsFormat.METADATA.copyLayer(palettized$states, 0));
    }

    @Override
    public NibbleArray eid$getM1High() {
        return palettized$wrapNibbles(EndlessIdsFormat.METADATA.copyLayer(palettized$states, 1));
    }

    @Override
    public byte[] eid$getM2() {
        return EndlessIdsFormat.METADATA.copyLayer(palettized$states, 2);
    }

    @Unique
    private static NibbleArray palettized$wrapNibbles(byte[] nibbles) {
        final int NIBBLE_BITS = 4;
        return nibbles == null ? null : new NibbleArray(nibbles, NIBBLE_BITS);
    }

    @Override
    public void eid$setB1(byte[] data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public void eid$setB2Low(NibbleArray data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public NibbleArray eid$createB2Low() {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public void eid$setB2High(NibbleArray data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public NibbleArray eid$createB2High() {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public void eid$setB3(byte[] data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public byte[] eid$createB3() {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public void eid$setM1Low(NibbleArray data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public void eid$setM1High(NibbleArray data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public NibbleArray eid$createM1High() {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public void eid$setM2(byte[] data) {
        throw palettized$rejectArrayWrite();
    }

    @Override
    public byte[] eid$createM2() {
        throw palettized$rejectArrayWrite();
    }

    @Unique
    private static UnsupportedOperationException palettized$rejectArrayWrite() {
        return new UnsupportedOperationException(
            "Palettized stores the blocks of a section in one palette of states, and has no EndlessIDs arrays to write "
                + "(expected eid$setID() and eid$setMetadata())");
    }
}
