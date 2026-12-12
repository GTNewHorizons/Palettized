package com.gtnewhorizons.palettized.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.gtnewhorizons.palettized.section.PalettizedFormat;
import com.gtnewhorizons.palettized.section.PalettizedSection;
import com.gtnewhorizons.palettized.section.TestSections;

/** Checks that {@link PalettizedSections} reads the block IDs of saved sections, and rejects damaged sections. */
class PalettizedSectionsTest {

    private static final long SEED = 2;

    /** A section converted from EndlessIDs' format reads back the block ID of each block. */
    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#valuePools")
    void convertedSectionReadsBackItsBlockIds(int distinctValues, int maxValue) throws IOException {
        int[] blockIds = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadata = TestSections.generateValues(SEED, distinctValues, TestSections.MAX_METADATA);
        NBTTagCompound sectionTag = TestSections.createEndlessIdsSection(0, blockIds, metadata);
        PalettizedFormat.convertEndlessIdsNbt(sectionTag);
        assertArrayEquals(blockIds, PalettizedSections.readBlockIds(sectionTag));
    }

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
    void sectionWithoutPalettesReadsAsNull() throws IOException {
        int[] air = new int[PalettizedSection.SIZE];
        assertNull(PalettizedSections.readBlockIds(TestSections.createEndlessIdsSection(0, air, air)));
    }

    @ParameterizedTest
    @MethodSource("com.gtnewhorizons.palettized.section.TestSections#damagedPalettizedInts")
    void damagedSectionThrowsIOException(int[] damagedInts) {
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setIntArray(PalettizedFormat.TAG, damagedInts);
        assertThrows(IOException.class, () -> PalettizedSections.readBlockIds(sectionTag));
    }
}
