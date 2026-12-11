package com.gtnewhorizons.palettized.mixins;

import javax.annotation.Nonnull;

import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizon.gtnhmixins.builders.MixinBuilder;

/** The mixins of Palettized. */
public enum Mixins implements IMixins {

    // spotless:off
    SECTION_STORAGE(new MixinBuilder("Blocks and metadata of chunk sections in a palette of states")
            .addCommonMixins("minecraft.MixinBlock", "minecraft.MixinChunk", "minecraft.MixinExtendedBlockStorage")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    SECTION_DATA(new MixinBuilder("EndlessIDs' block managers read and write the palettes for direct callers")
            .addCommonMixins("endlessids.MixinBlockIDManager", "endlessids.MixinBlockMetaManager")
            .setApplyIf(() -> true)
            .setPhase(Phase.EARLY)),
    CONVERSION_PROGRESS(new MixinBuilder("The conversion pass's progress on the loading screen")
            .addClientMixins("minecraft.MixinLoadingScreenRenderer")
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
