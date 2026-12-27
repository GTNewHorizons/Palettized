package com.armisael.palettized.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;

import com.armisael.palettized.section.IPalettizedSection;
import com.armisael.palettized.section.PalettizedFormat;
import com.armisael.palettized.section.TestSections;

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
        int[] air = new int[IPalettizedSection.SIZE];
        assertNull(PalettizedSections.readBlockIds(TestSections.createEndlessIdsSection(0, air, air)));
    }

    @Test
    void damagedSectionThrowsIOException() {
        NBTTagCompound sectionTag = new NBTTagCompound();
        sectionTag.setIntArray(PalettizedFormat.TAG, new int[] { IPalettizedSection.SIZE + 1 });
        assertThrows(IOException.class, () -> PalettizedSections.readBlockIds(sectionTag));
    }
}
