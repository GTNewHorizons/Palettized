package com.armisael.palettized.biome;

import static com.armisael.palettized.api.TestArrays.readValues;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.armisael.palettized.api.PalettizedChunks;
import com.armisael.palettized.api.TestArrays;
import com.gtnewhorizon.gtnhlib.datastructs.palette.PalettizedArray;

/** Checks {@link ColumnBiomes}. */
class BiomePalettesTest {

    private static final long SEED = 1;

    /**
     * Biome IDs reach {@link ColumnBiomes#UNSET}. {@code PalettizedArrayCodecTest} in GTNHLib covers the other layouts
     * of the array.
     */
    @ParameterizedTest
    @EnumSource(Form.class)
    void readBackHasTheBiomesWritten(Form form) {
        int[] biomeIds = generateBiomeIds();

        PalettizedArray<?> read = form.writeAndRead(PalettizedArray.copyOf(biomeIds, null));

        assertArrayEquals(biomeIds, readValues(read, ColumnBiomes.SIZE));
    }

    /** Vanilla's 0xFF reads as unset, and so does a chunk without a biome tag. */
    @Test
    void readsTheBiomeTagsOfEndlessIdsAndVanilla() throws IOException {
        final int SIZE = ColumnBiomes.SIZE;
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
        assertEquals(ColumnBiomes.UNSET, vanilla[1]);
        assertEquals(0x80, vanilla[2]);
        int[] unset = new int[SIZE];
        Arrays.fill(unset, ColumnBiomes.UNSET);
        assertArrayEquals(unset, withoutTag);
        assertNull(PalettizedChunks.readBiomes(vanillaTag));
        ColumnBiomes.convertNbt(vanillaTag);
        assertArrayEquals(vanilla, PalettizedChunks.readBiomes(vanillaTag));
    }

    /**
     * An array of one biome from values, a tag or narrowing is the shared array, and a cleared column narrows to the
     * unset one. An array that reads 0 past its one palette value isn't shared.
     */
    @Test
    void arraysOfOneBiomeAreShared() {
        final int BIOME_ID = 5;
        final int OTHER_BIOME_ID = 7;
        int[] values = new int[ColumnBiomes.SIZE];
        Arrays.fill(values, BIOME_ID);
        NBTTagCompound tag = new NBTTagCompound();
        ColumnBiomes.writeNbt(new PalettizedArray<>(ColumnBiomes.SIZE, BIOME_ID, null), tag);
        PalettizedArray<?> overwritten = new PalettizedArray<>(ColumnBiomes.SIZE, BIOME_ID, null).set(0, OTHER_BIOME_ID)
            .set(0, BIOME_ID);
        PalettizedArray<?> cleared = ColumnBiomes.getUnset()
            .set(0, BIOME_ID)
            .set(0, ColumnBiomes.UNSET);

        PalettizedArray<?> shared = ColumnBiomes.createBiomes(values);
        PalettizedArray<?> damaged = ColumnBiomes.readNbt(createIndexPastPaletteTag(BIOME_ID));

        assertSame(shared, ColumnBiomes.readNbt(tag));
        assertSame(shared, ColumnBiomes.narrow(overwritten));
        assertSame(ColumnBiomes.getUnset(), ColumnBiomes.narrow(cleared));
        assertNotSame(shared, damaged);
        assertEquals(0, damaged.get(1));
    }

    /** Returns the biomes of a column from the pool of {@link TestArrays#pickDistinct}. */
    private static int[] generateBiomeIds() {
        final int DISTINCT_VALUES = 1000;
        Random random = new Random(SEED);
        int[] pool = TestArrays.pickDistinct(random, DISTINCT_VALUES, ColumnBiomes.UNSET);
        int[] biomeIds = new int[ColumnBiomes.SIZE];
        for (int i = 0; i < biomeIds.length; i++) {
            biomeIds[i] = pool[random.nextInt(pool.length)];
        }
        biomeIds[0] = pool[0];
        biomeIds[1] = pool[pool.length - 1];
        return biomeIds;
    }

    /** Returns a tag of 2-bit biomes whose palette has {@code biomeId} alone, and whose entry 1 has index 3. */
    private static NBTTagCompound createIndexPastPaletteTag(int biomeId) {
        final int BITS = 2;
        int[] words = new int[ColumnBiomes.SIZE * BITS / Integer.SIZE];
        words[0] = 0b1100;
        int[] header = { ColumnBiomes.SIZE, BITS, 1, biomeId };
        int[] ints = Arrays.copyOf(header, header.length + words.length);
        System.arraycopy(words, 0, ints, header.length, words.length);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setIntArray(ColumnBiomes.TAG, ints);
        return tag;
    }

    enum Form {

        NBT {

            @Override
            PalettizedArray<?> writeAndRead(PalettizedArray<?> biomes) {
                NBTTagCompound tag = new NBTTagCompound();
                ColumnBiomes.writeNbt(biomes, tag);
                return ColumnBiomes.readNbt(tag);
            }
        },
        PACKET {

            /** A packet larger than {@link ColumnBiomes#MAX_PACKET_BYTES} overflows the buffer. */
            @Override
            PalettizedArray<?> writeAndRead(PalettizedArray<?> biomes) {
                ByteBuffer buffer = ByteBuffer.allocate(ColumnBiomes.MAX_PACKET_BYTES);
                ColumnBiomes.writePacket(biomes, buffer);
                buffer.flip();
                PalettizedArray<?> read = ColumnBiomes.readPacket(buffer);
                assertEquals(buffer.limit(), buffer.position());
                return read;
            }
        },
        ENDLESS_IDS_ARRAY {

            @Override
            PalettizedArray<?> writeAndRead(PalettizedArray<?> biomes) {
                return ColumnBiomes.copyOf(ColumnBiomes.expand(biomes));
            }
        };

        abstract PalettizedArray<?> writeAndRead(PalettizedArray<?> biomes);
    }
}
