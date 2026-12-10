package com.gtnewhorizons.palettized.section;

import javax.annotation.Nullable;

import net.minecraft.block.Block;

import com.gtnewhorizons.palettized.palette.PalettizedArray;

/** Resolves the block IDs of a block ID palette. */
public final class BlockIds {

    private BlockIds() {}

    /**
     * Returns the block with the ID, or null for an ID that no block has. FML's registry returns air for such an ID,
     * and a palette entry of air with another ID would let {@link PalettizedArray#trySetObject} write the wrong ID.
     */
    @Nullable
    public static Object resolveBlock(int id) {
        Block block = Block.getBlockById(id);
        return Block.getIdFromBlock(block) == id ? block : null;
    }
}
