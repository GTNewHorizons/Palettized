package com.armisael.palettized.section;

import java.util.Arrays;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByteArray;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;

/**
 * The terrain of a section in the NBT of a chunk save. The tag has the arrays of the section without a copy, and
 * {@link #func_150292_c} encodes the arrays on each call. {@code MixinNBTTagByteArray} writes the encoded bytes when
 * other code writes the tag.
 */
public final class TerrainTag extends NBTTagByteArray {

    private final Terrain<BlockState> terrain;

    TerrainTag(Terrain<BlockState> terrain) {
        super(new byte[0]);
        this.terrain = terrain;
    }

    @Override
    public byte[] func_150292_c() {
        return TerrainFormat.encode(terrain, RuntimeStates.INSTANCE);
    }

    @Override
    public NBTBase copy() {
        return new NBTTagByteArray(func_150292_c());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof NBTTagByteArray
            && Arrays.equals(func_150292_c(), ((NBTTagByteArray) other).func_150292_c());
    }

    @Override
    public int hashCode() {
        return getId() ^ Arrays.hashCode(func_150292_c());
    }

    @Override
    public String toString() {
        return "[" + func_150292_c().length + " bytes]";
    }
}
