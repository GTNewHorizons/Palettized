package com.armisael.palettized.section;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.armisael.palettized.api.PalettizedSections;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;

/** Checks that {@link TerrainFormat} reads back the blocks and the light of a section. */
class TerrainFormatTest {

    private static final long SEED = 1;

    /**
     * Returns a section of 2 states and a section of 257 states, each with a uniform layer and an array in both orders,
     * and with an array in a world without sky.
     */
    static Stream<Arguments> terrainCases() {
        byte[] uniform = SectionLight.getFilledBytes(7);
        byte[] array = createLight();
        byte[][][] lights = { { uniform, array }, { array, uniform }, { array, null } };
        return Stream.of(2, 257)
            .flatMap(
                distinctValues -> Stream.of(lights)
                    .map(light -> Arguments.of(distinctValues, TestSections.MAX_BLOCK_ID, light[0], light[1])));
    }

    private static byte[] createLight() {
        byte[] light = new byte[SectionLight.BYTES];
        new Random(SEED).nextBytes(light);
        return light;
    }

    /** A section has as many states as distinct values, so the section of 257 values has 16-bit indices. */
    @ParameterizedTest
    @MethodSource("terrainCases")
    void readBackHasTheTerrainWritten(int distinctValues, int maxValue, byte[] blockLight, @Nullable byte[] skyLight) {
        int[] blockIds = TestSections.generateValues(SEED, distinctValues, maxValue);
        int[] metadata = TestSections.deriveMetadata(blockIds);
        LocalStates written = new LocalStates();
        PalettizedArray<?> states = PalettizedArray
            .copyOf(TestSections.encodeStates(written, blockIds, metadata), null);

        byte[] bytes = TerrainFormat.encode(new Terrain<>(states, blockLight, skyLight), written);
        LocalStates readStates = new LocalStates();
        Terrain<?> read = TerrainFormat.decode(bytes, readStates, null);

        assertArrayEquals(blockIds, TestSections.decodeBlockIds(readStates, read.states()));
        assertArrayEquals(metadata, TestSections.decodeMetadata(readStates, read.states()));
        assertArrayEquals(blockLight, read.blockLight());
        assertArrayEquals(skyLight, read.skyLight());
        assertTrue(
            bytes.length
                <= PalettizedSectionFormat.MAX_SECTION_PACKET_BYTES + countBytes(blockLight) + countBytes(skyLight));
    }

    private static int countBytes(@Nullable byte[] light) {
        if (light == null) {
            return 0;
        }
        return SectionLight.findSingleValue(light) >= 0 ? 1 : 1 + SectionLight.BYTES;
    }

    /** A section of 4,096 states with 8 saved values each takes more bytes than a section's part of a chunk packet. */
    @Test
    void terrainLargerThanAPacketReadsBack() {
        int[] values = new int[PalettizedSection.SIZE];
        Arrays.setAll(values, i -> i);
        StateCodec states = new SavedValueStates();
        byte[] light = SectionLight.getFilledBytes(0);

        byte[] bytes = TerrainFormat.encode(new Terrain<>(PalettizedArray.copyOf(values, null), light, light), states);
        Terrain<?> read = TerrainFormat.decode(bytes, states, null);

        assertTrue(bytes.length > PalettizedSectionFormat.MAX_SECTION_PACKET_BYTES + SectionLight.BYTES * 2);
        assertArrayEquals(values, TestSections.decodeBlockIds(states, read.states()));
    }

    /** A state for each block ID, with saved values that take 5 bytes each. The value of a state is its block ID. */
    private static final class SavedValueStates implements StateCodec {

        private static final int SAVED_VALUES = 8;

        @Override
        public int getBlockId(int value) {
            return value;
        }

        @Override
        public int getMetadata(int value) {
            return 0;
        }

        @Override
        public int[] getSavedNumbers(int value) {
            int[] savedNumbers = new int[SAVED_VALUES];
            Arrays.fill(savedNumbers, Integer.MAX_VALUE - value);
            return savedNumbers;
        }

        @Override
        public int getValue(int blockId, int metadata, int[] savedNumbers) {
            assertArrayEquals(getSavedNumbers(blockId), savedNumbers);
            return blockId;
        }
    }

    /**
     * A section of an older save reads as the same terrain from EndlessIDs' tags and from the int array of Palettized.
     * The section has more than 256 pairs, so the palette takes 16-bit indices.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void sectionOfAnOlderSaveReadsAsTerrain(boolean intArray) throws IOException {
        final int DISTINCT_VALUES = 1000;
        int[] blockIds = TestSections.generateValues(SEED, DISTINCT_VALUES, TestSections.MAX_BLOCK_ID);
        int[] metadata = TestSections.generateValues(SEED, DISTINCT_VALUES, TestSections.MAX_METADATA);
        NBTTagCompound older;
        if (intArray) {
            LocalStates states = new LocalStates();
            int[] values = TestSections.encodeStates(states, blockIds, metadata);
            older = new NBTTagCompound();
            older.setIntArray(
                TerrainFormat.TAG,
                PalettizedArrayCodec.writeInts(PalettizedArray.copyOf(values, null), states));
        } else {
            older = TestSections.createEndlessIdsSection(0, blockIds, metadata);
        }
        byte[] blockLight = createLight();
        older.setByteArray("BlockLight", blockLight);
        older.setByteArray("SkyLight", SectionLight.getFilledBytes(9));

        byte[] terrain = TerrainFormat.readSectionTag(older);

        NBTTagCompound section = new NBTTagCompound();
        section.setByteArray(TerrainFormat.TAG, terrain);
        assertArrayEquals(blockIds, PalettizedSections.readBlockIds(section));
        assertArrayEquals(metadata, PalettizedSections.readMetadata(section));
        Terrain<?> read = TerrainFormat.decode(terrain, new LocalStates(), null);
        assertArrayEquals(blockLight, read.blockLight());
        assertArrayEquals(SectionLight.getFilledBytes(9), read.skyLight());
        TerrainFormat.removeTags(older);
        older.removeTag("Y");
        assertTrue(older.hasNoTags());
    }

    /** Only a section of air without block light, and in full skylight or without sky, reads as a missing section. */
    @Test
    void onlyLitAirIsEmpty() {
        LocalStates states = new LocalStates();
        PalettizedArray<?> air = new PalettizedArray<>(PalettizedSection.SIZE, states.getValue(0, 0), null);
        PalettizedArray<?> stone = new PalettizedArray<>(PalettizedSection.SIZE, states.getValue(1, 0), null);
        byte[] dark = SectionLight.getFilledBytes(0);
        byte[] full = SectionLight.getFilledBytes(SectionLight.FULL_SKY);

        assertTrue(TerrainFormat.isEmpty(TerrainFormat.encode(new Terrain<>(air, dark, full), states)));
        assertTrue(TerrainFormat.isEmpty(TerrainFormat.encode(new Terrain<>(air, dark, null), states)));
        assertFalse(TerrainFormat.isEmpty(TerrainFormat.encode(new Terrain<>(air, dark, dark), states)));
        assertFalse(TerrainFormat.isEmpty(TerrainFormat.encode(new Terrain<>(air, full, full), states)));
        assertFalse(TerrainFormat.isEmpty(TerrainFormat.encode(new Terrain<>(stone, dark, full), states)));
        assertEquals(
            1,
            TerrainFormat.decode(TerrainFormat.getEmpty(), states, null)
                .states()
                .getPaletteSize());
    }
}
