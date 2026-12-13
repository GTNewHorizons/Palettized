package com.gtnewhorizons.palettized.mixins.early.minecraft;

import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManager;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.falsepattern.endlessids.constants.ExtendedConstants;
import com.falsepattern.endlessids.mixin.helpers.ChunkBiomeHook;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizons.palettized.biome.BiomeLayout;
import com.gtnewhorizons.palettized.biome.ColumnBiomes;
import com.gtnewhorizons.palettized.biome.PalettizedColumn;

/**
 * Stores column biomes in a palette in place of EndlessIDs' array. An array that {@link #getBiomeShortArray} hands out
 * stays the storage until the next save.
 *
 * <p>
 * After EndlessIDs (900)
 * Before ArchaicFix (1100)
 */
@Mixin(value = Chunk.class, priority = 1000)
public abstract class MixinChunkBiomes implements PalettizedColumn, ChunkBiomeHook {

    @Shadow
    public World worldObj;
    @Shadow
    @Final
    public int xPosition;
    @Shadow
    @Final
    public int zPosition;
    @Shadow(remap = false)
    private short[] eid$blockBiomeShortArray;

    // readers check the array first. The palette stays while the array is out, and a save sets the palette before it
    // drops the array, so another thread finds the array or the palette
    @Unique
    private volatile PalettizedArray<?> palettized$biomes;
    @Unique
    private volatile short[] palettized$biomeArray;

    @Inject(method = "<init>(Lnet/minecraft/world/World;II)V", at = @At("RETURN"))
    private void palettized$replaceBiomeArray(CallbackInfo ci) {
        palettized$biomes = BiomeLayout.COLUMN.getUnset();
        eid$blockBiomeShortArray = null;
    }

    @Override
    public PalettizedArray<?> palettized$getBiomes() {
        short[] biomeArray = palettized$biomeArray;
        return biomeArray != null ? ColumnBiomes.copyOf(biomeArray) : palettized$biomes;
    }

    @Override
    public void palettized$setBiomes(PalettizedArray<?> biomes) {
        palettized$biomes = biomes;
        palettized$biomeArray = null;
    }

    @Override
    public void palettized$narrowBiomes() {
        short[] biomeArray = palettized$biomeArray;
        palettized$setBiomes(
            biomeArray != null ? ColumnBiomes.copyOf(biomeArray) : BiomeLayout.COLUMN.narrow(palettized$biomes));
    }

    @Override
    public short[] getBiomeShortArray() {
        short[] biomeArray = palettized$biomeArray;
        if (biomeArray == null) {
            biomeArray = ColumnBiomes.expand(palettized$biomes);
            palettized$biomeArray = biomeArray;
        }
        return biomeArray;
    }

    @Override
    public void setBiomeShortArray(short[] biomeArray) {
        palettized$biomeArray = biomeArray;
    }

    /**
     * @author Palettized
     * @reason The biome palette replaces EndlessIDs' biome array
     */
    @Overwrite
    public BiomeGenBase getBiomeGenForWorldCoords(int x, int z, WorldChunkManager manager) {
        int index = z << 4 | x;
        int biomeId = palettized$getBiomeId(index);
        if (biomeId == BiomeLayout.UNSET) {
            // the client doesn't receive the world seed, so its world generator would compute other biomes
            if (worldObj.isRemote) {
                return BiomeGenBase.ocean;
            }
            biomeId = manager.getBiomeGenAt((xPosition << 4) + x, (zPosition << 4) + z).biomeID
                & ExtendedConstants.biomeIDMask;
            palettized$setBiomeId(index, biomeId);
        }
        BiomeGenBase biome = BiomeGenBase.getBiome(biomeId);
        return biome != null ? biome : BiomeGenBase.plains;
    }

    @Unique
    private int palettized$getBiomeId(int index) {
        short[] biomeArray = palettized$biomeArray;
        return biomeArray != null ? biomeArray[index] & ExtendedConstants.biomeIDMask : palettized$biomes.get(index);
    }

    @Unique
    private void palettized$setBiomeId(int index, int biomeId) {
        short[] biomeArray = palettized$biomeArray;
        if (biomeArray != null) {
            biomeArray[index] = (short) biomeId;
            return;
        }
        PalettizedArray<?> biomes = palettized$biomes;
        PalettizedArray<?> updated = biomes.set(index, biomeId);
        // a volatile store costs a fence, and set() usually returns the same array
        if (updated != biomes) {
            palettized$biomes = updated;
        }
    }
}
