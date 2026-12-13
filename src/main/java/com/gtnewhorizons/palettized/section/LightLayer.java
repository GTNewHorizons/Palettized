package com.gtnewhorizons.palettized.section;

/** The two light layers of a section, by the name of each layer's tag in vanilla's section tag. */
public enum LightLayer {

    BLOCK("BlockLight"),
    SKY("SkyLight");

    private final String tag;

    LightLayer(String tag) {
        this.tag = tag;
    }

    public String getTag() {
        return tag;
    }
}
