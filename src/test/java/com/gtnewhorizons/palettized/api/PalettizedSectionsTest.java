package com.gtnewhorizons.palettized.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;
import com.gtnewhorizons.palettized.section.PalettizedFormat;
import com.gtnewhorizons.palettized.section.PalettizedSection;
import com.gtnewhorizons.palettized.section.TestSections;

/** Checks that {@link PalettizedSections} reads the block IDs of saved sections, and rejects damaged sections. */
class PalettizedSectionsTest {

    @Test
    void damagedIndexReadsAsAir() throws IOException {
        final int PALETTE_BLOCK_ID = 5;
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setIntArray(PalettizedFormat.TAG, TestSections.createDamagedIndexInts(PALETTE_BLOCK_ID));
        int[] blockIds = PalettizedSections.readBlockIds(sectionTag);
        assertEquals(PALETTE_BLOCK_ID, blockIds[0]);
        assertEquals(0, blockIds[1]);
    }

    @Test
    void sectionWithoutPaletteReadsAsNull() throws IOException {
        int[] air = new int[PalettizedSection.SIZE];
        assertNull(PalettizedSections.readBlockIds(TestSections.createEndlessIdsSection(0, air, air)));
    }

    @Test
    void readMetadataReturnsTheMetadataOfEachBlock() throws IOException {
        final long SEED = 2;
        final int DISTINCT_VALUES = 17;
        int[] blockIds = TestSections.generateValues(SEED, DISTINCT_VALUES, TestSections.MAX_BLOCK_ID);
        int[] metadata = TestSections.generateValues(SEED, DISTINCT_VALUES, TestSections.MAX_METADATA);
        NBTTagCompound sectionTag = TestSections.createEndlessIdsSection(0, blockIds, metadata);
        PalettizedFormat.convertEndlessIdsNbt(sectionTag);
        assertArrayEquals(metadata, PalettizedSections.readMetadata(sectionTag));
    }

    @Test
    void damagedSectionThrowsIOException() {
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setIntArray(PalettizedFormat.TAG, new int[] { PalettizedArrayCodec.LAYOUT_VERSION + 1 });
        assertThrows(IOException.class, () -> PalettizedSections.readBlockIds(sectionTag));
    }
}
