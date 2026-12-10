package com.gtnewhorizons.palettized.section;

/** Maps the values of a state array to the block ID and metadata of each state, and back. */
public interface StateCodec {

    int getBlockId(int value);

    int getMetadata(int value);

    int getValue(int blockId, int metadata);
}
