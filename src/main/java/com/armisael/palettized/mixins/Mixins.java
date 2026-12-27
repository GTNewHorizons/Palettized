package com.armisael.palettized.mixins;

import javax.annotation.Nonnull;

import com.falsepattern.endlessids.config.GeneralConfig;
import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizon.gtnhmixins.builders.MixinBuilder;

/** The mixins of Palettized. */
public enum Mixins implements IMixins {

    // spotless:off
    SECTION_STORAGE(new MixinBuilder("Blocks and metadata of chunk sections in a palette of states")
            .addCommonMixins("minecraft.MixinChunk", "minecraft.MixinExtendedBlockStorage")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    // the mixin shadows a field that EndlessIDs adds only with `extendBiome`. Skipping the mixin lets preInit report
    // the setting
    COLUMN_BIOMES(new MixinBuilder("Biomes of chunk columns in a palette")
            .addCommonMixins("minecraft.MixinChunkBiomes")
            .setApplyIf(() -> GeneralConfig.extendBiome)
            .setPhase(Phase.EARLY)),
    CHUNK_CACHE_STATES(new MixinBuilder("Saved values in ChunkCache")
            .addCommonMixins("minecraft.MixinChunkCache")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    BLOCK_CHANGE_SAVED_VALUES(new MixinBuilder("Saved values in block change packets")
            .addCommonMixins("minecraft.MixinS23PacketBlockChange")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    PISTON_SAVED_VALUES(new MixinBuilder("Saved values of blocks that pistons move")
            .addCommonMixins("minecraft.MixinBlockPistonBase", "minecraft.MixinTileEntityPiston", "minecraft.MixinWorld")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    BLOCK_SNAPSHOT_SAVED_VALUES(new MixinBuilder("Saved values of blocks that a cancelled placement restores")
            .addCommonMixins("forge.MixinBlockSnapshot")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    SECTION_DATA(new MixinBuilder("EndlessIDs' block managers read and write the palettes for direct callers")
            .addCommonMixins("endlessids.MixinBlockIDManager", "endlessids.MixinBlockMetaManager")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    CHUNK_STORAGE(new MixinBuilder("Chunks in Palettized files in place of region files")
            .addCommonMixins(
                    "minecraft.AccessorPendingChunk",
                    "minecraft.MixinAnvilChunkLoader",
                    "minecraft.MixinMinecraftServer",
                    "minecraft.MixinNBTTagByteArray",
                    "minecraft.MixinWorldServer")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    LOADING_SCREEN_PROGRESS(new MixinBuilder("The progress of the conversion pass and of the close on the loading screen")
            .addClientMixins("minecraft.MixinLoadingScreenRenderer", "minecraft.MixinMinecraft")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY));
    // spotless:on

    private final MixinBuilder builder;

    Mixins(MixinBuilder builder) {
        this.builder = builder;
    }

    @Nonnull
    @Override
    public MixinBuilder getBuilder() {
        return builder;
    }
}
