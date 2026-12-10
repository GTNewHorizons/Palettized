package com.gtnewhorizons.palettized.mixins.early.minecraft;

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

import com.falsepattern.endlessids.Hooks;
import com.falsepattern.endlessids.mixin.helpers.SubChunkBlockHook;
import com.gtnewhorizons.palettized.palette.PalettizedArray;
import com.gtnewhorizons.palettized.section.BlockIds;
import com.gtnewhorizons.palettized.section.EndlessIdsFormat;
import com.gtnewhorizons.palettized.section.PalettizedSection;

/**
 * Stores the block IDs and metadata of a section in two palettes in place of EndlessIDs' arrays. The priority puts this
 * mixin after EndlessIDs' mixin of the class, so these methods replace the methods of the same name that EndlessIDs
 * adds.
 */
@Mixin(value = ExtendedBlockStorage.class, priority = 2000)
public abstract class MixinExtendedBlockStorage implements PalettizedSection, SubChunkBlockHook {

    @Unique
    private static final int MAX_BLOCK_ID = 0xFFFFFF;
    @Unique
    private static final int MAX_METADATA = 0xFFFF;
    // set() returns a copy for a value that a one-value array doesn't have, so a one-value array doesn't change. New
    // sections share these two arrays until a set() of another value or a load replaces the section's array
    @Unique
    private static final PalettizedArray palettized$AIR = new PalettizedArray(SIZE, 0, BlockIds::resolveBlock);
    @Unique
    private static final PalettizedArray palettized$NO_METADATA = new PalettizedArray(SIZE, 0, null);

    @Shadow
    private int blockRefCount;
    @Shadow
    private int tickRefCount;
    @Shadow
    private byte[] blockLSBArray;
    @Shadow
    private NibbleArray blockMetadataArray;

    @Unique
    private PalettizedArray palettized$blockIds;
    @Unique
    private PalettizedArray palettized$metadata;

    @Inject(method = "<init>(IZ)V", at = @At("RETURN"))
    private void palettized$replaceArrays(CallbackInfo ci) {
        palettized$blockIds = palettized$AIR;
        palettized$metadata = palettized$NO_METADATA;
        blockLSBArray = null;
        blockMetadataArray = null;
    }

    @Override
    public PalettizedArray palettized$getBlockIds() {
        return palettized$blockIds;
    }

    @Override
    public void palettized$setBlockIds(PalettizedArray blockIds, @Nullable int[] paletteCounts) {
        palettized$blockIds = blockIds;
        if (paletteCounts != null) {
            palettized$countBlocksByPalette(paletteCounts);
        } else {
            palettized$countBlocks();
        }
    }

    @Override
    public PalettizedArray palettized$getMetadata() {
        return palettized$metadata;
    }

    @Override
    public void palettized$setMetadata(PalettizedArray metadata) {
        palettized$metadata = metadata;
    }

    @Unique
    private void palettized$countBlocksByPalette(int[] paletteCounts) {
        int blocks = 0;
        int tickingBlocks = 0;
        for (int i = 0; i < paletteCounts.length; i++) {
            Object block = palettized$blockIds.getPaletteObject(i);
            if (block != null && block != Blocks.air) {
                blocks += paletteCounts[i];
                if (((Block) block).getTickRandomly()) {
                    tickingBlocks += paletteCounts[i];
                }
            }
        }
        blockRefCount = blocks;
        tickRefCount = tickingBlocks;
    }

    @Unique
    private void palettized$countBlocks() {
        int blocks = 0;
        int tickingBlocks = 0;
        for (int i = 0; i < SIZE; i++) {
            Object block = palettized$blockIds.getObject(i);
            if (block != null && block != Blocks.air) {
                blocks++;
                if (((Block) block).getTickRandomly()) {
                    tickingBlocks++;
                }
            }
        }
        blockRefCount = blocks;
        tickRefCount = tickingBlocks;
    }

    // vanilla's method counts the blocks after a load reads the arrays. palettized$setBlockIds() counts them when it
    // replaces the block IDs, and func_150818_a() keeps the counts on every block change
    @Inject(method = "removeInvalidBlocks", at = @At("HEAD"), cancellable = true)
    private void palettized$keepCounts(CallbackInfo ci) {
        ci.cancel();
    }

    /**
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public Block getBlockByExtId(int x, int y, int z) {
        Object block = palettized$blockIds.getObject(y << 8 | z << 4 | x);
        return block != null ? (Block) block : Blocks.air;
    }

    /**
     * Counts the blocks as EndlessIDs' version of the method does.
     *
     * @author Palettized
     * @reason The block ID palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void func_150818_a(int x, int y, int z, Block newBlock) {
        Block oldBlock = getBlockByExtId(x, y, z);
        if (oldBlock != Blocks.air) {
            --blockRefCount;
            if (oldBlock.getTickRandomly()) {
                --tickRefCount;
            }
        }
        if (newBlock != Blocks.air) {
            ++blockRefCount;
            if (newBlock.getTickRandomly()) {
                ++tickRefCount;
            }
        }
        int index = y << 8 | z << 4 | x;
        // a block that the palette already has needs no ID lookup in FML's registry
        if (!palettized$blockIds.trySetObject(index, newBlock)) {
            // throws, or keeps the old block, by EndlessIDs' catchUnregisteredBlocks setting
            palettized$setBlockId(index, Hooks.getIdFromBlockWithCheck(newBlock, oldBlock));
        }
    }

    @Unique
    private void palettized$setBlockId(int index, int id) {
        PalettizedArray updated = palettized$blockIds.set(index, id);
        // a reference store costs a GC write barrier, and set() usually returns the same array
        if (updated != palettized$blockIds) {
            palettized$blockIds = updated;
        }
    }

    /**
     * @author Palettized
     * @reason The metadata palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public int getExtBlockMetadata(int x, int y, int z) {
        return palettized$metadata.get(y << 8 | z << 4 | x);
    }

    /**
     * @author Palettized
     * @reason The metadata palette replaces EndlessIDs' arrays
     */
    @Overwrite
    public void setExtBlockMetadata(int x, int y, int z, int metadata) {
        PalettizedArray updated = palettized$metadata.set(y << 8 | z << 4 | x, metadata & MAX_METADATA);
        if (updated != palettized$metadata) {
            palettized$metadata = updated;
        }
    }

    // EndlessIDs' block access, which other mods call. Like EndlessIDs' versions, eid$setID() and eid$setMetadata()
    // don't count blocks

    @Override
    public int eid$getID(int x, int y, int z) {
        return palettized$blockIds.get(y << 8 | z << 4 | x);
    }

    @Override
    public void eid$setID(int x, int y, int z, int id) {
        palettized$setBlockId(y << 8 | z << 4 | x, id & MAX_BLOCK_ID);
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
        return EndlessIdsFormat.BLOCK_IDS.computeFlag(palettized$blockIds);
    }

    @Override
    public int eid$getMetadataMask() {
        return EndlessIdsFormat.METADATA.computeFlag(palettized$metadata);
    }

    // EndlessIDs' arrays, as copies. A write to a copy doesn't reach the palettes

    @Override
    public byte[] eid$getB1() {
        return EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$blockIds, 0);
    }

    @Override
    public NibbleArray eid$getB2Low() {
        return palettized$wrapNibbles(EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$blockIds, 1));
    }

    @Override
    public NibbleArray eid$getB2High() {
        return palettized$wrapNibbles(EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$blockIds, 2));
    }

    @Override
    public byte[] eid$getB3() {
        return EndlessIdsFormat.BLOCK_IDS.copyLayer(palettized$blockIds, 3);
    }

    @Override
    public NibbleArray eid$getM1Low() {
        return palettized$wrapNibbles(EndlessIdsFormat.METADATA.copyLayer(palettized$metadata, 0));
    }

    @Override
    public NibbleArray eid$getM1High() {
        return palettized$wrapNibbles(EndlessIdsFormat.METADATA.copyLayer(palettized$metadata, 1));
    }

    @Override
    public byte[] eid$getM2() {
        return EndlessIdsFormat.METADATA.copyLayer(palettized$metadata, 2);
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
            "Palettized stores the blocks of a section in palettes, and has no EndlessIDs arrays to write "
                + "(expected eid$setID() and eid$setMetadata())");
    }
}
