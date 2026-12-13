package com.gtnewhorizons.palettized.biome;

import static com.gtnewhorizons.palettized.api.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.Stream;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArrayCodec;
import com.gtnewhorizons.palettized.api.TestArrays;

/** Checks {@link BiomeLayout} and {@link ColumnBiomes}. */
class BiomePalettesTest {

    private static final long SEED = 1;

    static Stream<Arguments> roundTripCases() {
        return Stream.of(BiomeLayout.values())
            .flatMap(
                layout -> Stream.of(Form.values())
                    .filter(form -> form.hasLayout(layout))
                    .map(form -> Arguments.of(layout, form)));
    }

    /**
     * Biome IDs reach {@link BiomeLayout#UNSET}, and a section has more than 256 biomes, so it stores values without a
     * palette. {@code PalettizedArrayCodecTest} in GTNHLib covers the other layouts of the array.
     */
    @ParameterizedTest
    @MethodSource("roundTripCases")
    void readBackHasTheBiomesWritten(BiomeLayout layout, Form form) {
        int[] biomeIds = generateBiomeIds(layout);

        PalettizedArray<?> read = form.writeAndRead(layout, PalettizedArray.copyOf(biomeIds, null));

        assertArrayEquals(biomeIds, readValues(read, layout.getSize()));
    }

    /** Vanilla's 0xFF reads as unset, and so does a chunk without a biome tag. */
    @Test
    void readsTheBiomeTagsOfEndlessIdsAndVanilla() {
        final int SIZE = BiomeLayout.COLUMN.getSize();
        NBTTagCompound endlessIdsTag = new NBTTagCompound();
        byte[] endlessIdsBytes = new byte[2 * SIZE];
        endlessIdsBytes[2] = 0x34;
        endlessIdsBytes[3] = 0x12;
        endlessIdsTag.setByteArray("Biomes16v2", endlessIdsBytes);
        NBTTagCompound vanillaTag = new NBTTagCompound();
        byte[] vanillaBytes = new byte[SIZE];
        vanillaBytes[1] = (byte) 0xFF;
        vanillaBytes[2] = (byte) 0x80;
        vanillaTag.setByteArray("Biomes", vanillaBytes);

        int[] endlessIds = readValues(ColumnBiomes.readNbt(endlessIdsTag), SIZE);
        int[] vanilla = readValues(ColumnBiomes.readNbt(vanillaTag), SIZE);
        int[] withoutTag = readValues(ColumnBiomes.readNbt(new NBTTagCompound()), SIZE);

        assertEquals(0, endlessIds[0]);
        assertEquals(0x1234, endlessIds[1]);
        assertEquals(0, vanilla[0]);
        assertEquals(BiomeLayout.UNSET, vanilla[1]);
        assertEquals(0x80, vanilla[2]);
        int[] unset = new int[SIZE];
        Arrays.fill(unset, BiomeLayout.UNSET);
        assertArrayEquals(unset, withoutTag);
    }

    /**
     * An array of one biome from values, a tag or narrowing is the shared array, and a cleared section narrows to the
     * unset one. An array that reads 0 past its one palette value isn't shared.
     */
    @ParameterizedTest
    @EnumSource(BiomeLayout.class)
    void arraysOfOneBiomeAreShared(BiomeLayout layout) {
        final int BIOME_ID = 5;
        final int OTHER_BIOME_ID = 7;
        int[] values = new int[layout.getSize()];
        Arrays.fill(values, BIOME_ID);
        NBTTagCompound tag = new NBTTagCompound();
        layout.writeNbt(new PalettizedArray<>(layout.getSize(), BIOME_ID, null), tag);
        PalettizedArray<?> overwritten = new PalettizedArray<>(layout.getSize(), BIOME_ID, null).set(0, OTHER_BIOME_ID)
            .set(0, BIOME_ID);
        PalettizedArray<?> cleared = layout.getUnset()
            .set(0, BIOME_ID)
            .set(0, BiomeLayout.UNSET);

        PalettizedArray<?> shared = layout.createBiomes(values);
        PalettizedArray<?> damaged = layout.readNbt(createIndexPastPaletteTag(layout, BIOME_ID));

        assertSame(shared, layout.readNbt(tag));
        assertSame(shared, layout.narrow(overwritten));
        assertSame(layout.getUnset(), layout.narrow(cleared));
        assertNotSame(shared, damaged);
        assertEquals(0, damaged.get(1));
    }

    /** Returns the biomes of a column or section from the pool of {@link TestArrays#pickDistinct}. */
    private static int[] generateBiomeIds(BiomeLayout layout) {
        final int DISTINCT_VALUES = 1000;
        Random random = new Random(SEED + layout.getSize());
        int[] pool = TestArrays.pickDistinct(random, DISTINCT_VALUES, BiomeLayout.UNSET);
        int[] biomeIds = new int[layout.getSize()];
        for (int i = 0; i < biomeIds.length; i++) {
            biomeIds[i] = pool[random.nextInt(pool.length)];
        }
        biomeIds[0] = pool[0];
        biomeIds[1] = pool[pool.length - 1];
        return biomeIds;
    }

    /** Returns a tag of 2-bit biomes whose palette has {@code biomeId} alone, and whose entry 1 has index 3. */
    private static NBTTagCompound createIndexPastPaletteTag(BiomeLayout layout, int biomeId) {
        final int BITS = 2;
        int[] words = new int[layout.getSize() * BITS / Integer.SIZE];
        words[0] = 0b1100;
        int[] header = { PalettizedArrayCodec.LAYOUT_VERSION, layout.getSize(), BITS, 1, biomeId };
        int[] ints = Arrays.copyOf(header, header.length + words.length);
        System.arraycopy(words, 0, ints, header.length, words.length);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setIntArray(BiomeLayout.TAG, ints);
        return tag;
    }

    enum Form {

        NBT {

            @Override
            PalettizedArray<?> writeAndRead(BiomeLayout layout, PalettizedArray<?> biomes) {
                NBTTagCompound tag = new NBTTagCompound();
                layout.writeNbt(biomes, tag);
                return layout.readNbt(tag);
            }
        },
        PACKET {

            /** A packet larger than {@link ColumnBiomes#MAX_PACKET_BYTES} overflows the buffer. */
            @Override
            PalettizedArray<?> writeAndRead(BiomeLayout layout, PalettizedArray<?> biomes) {
                ByteBuffer buffer = ByteBuffer.allocate(ColumnBiomes.MAX_PACKET_BYTES);
                layout.writePacket(biomes, buffer);
                buffer.flip();
                PalettizedArray<?> read = layout.readPacket(buffer);
                assertEquals(buffer.limit(), buffer.position());
                return read;
            }

            // section biomes aren't sent
            @Override
            boolean hasLayout(BiomeLayout layout) {
                return layout == BiomeLayout.COLUMN;
            }
        },
        ENDLESS_IDS_ARRAY {

            @Override
            PalettizedArray<?> writeAndRead(BiomeLayout layout, PalettizedArray<?> biomes) {
                return ColumnBiomes.copyOf(ColumnBiomes.expand(biomes));
            }

            @Override
            boolean hasLayout(BiomeLayout layout) {
                return layout == BiomeLayout.COLUMN;
            }
        };

        abstract PalettizedArray<?> writeAndRead(BiomeLayout layout, PalettizedArray<?> biomes);

        boolean hasLayout(BiomeLayout layout) {
            return true;
        }
    }
}
