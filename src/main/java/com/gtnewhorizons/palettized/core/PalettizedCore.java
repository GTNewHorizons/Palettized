package com.gtnewhorizons.palettized.core;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.IEarlyMixinLoader;
import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizons.palettized.mixins.Mixins;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;

/**
 * Loads the mixins of Palettized into vanilla and EndlessIDs before their classes load, and adds
 * {@link com.gtnewhorizons.palettized.world.PalettizedCoreContainer}.
 */
@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.TransformerExclusions({ "com.gtnewhorizons.palettized.core" })
public class PalettizedCore implements IFMLLoadingPlugin, IEarlyMixinLoader {

    @Override
    public String getMixinConfig() {
        return "mixins.palettized.early.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedCoreMods) {
        return IMixins.getEarlyMixins(Mixins.class, loadedCoreMods);
    }

    @Override
    public String[] getASMTransformerClass() {
        return null;
    }

    // FML calls getModContainerClass() before FMLDeobfTweaker registers the transformer that remaps Minecraft class
    // names. A class literal here would load the container before that transformer, and the transformer exclusion of
    // this package would skip the container too
    @Override
    public String getModContainerClass() {
        return "com.gtnewhorizons.palettized.world.PalettizedCoreContainer";
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {}

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
