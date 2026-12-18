package com.gtnewhorizons.palettized.state;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;

import com.gtnewhorizon.gtnhlib.api.blockstate.BlockState;
import com.gtnewhorizon.gtnhlib.api.blockstate.BlockStates;
import com.gtnewhorizon.gtnhlib.api.blockstate.PropertyDefinition;
import com.gtnewhorizon.gtnhlib.api.blockstate.SavedProperty;
import com.gtnewhorizons.palettized.Palettized;

/**
 * Converts the saved values of block states to the world numbers of the loaded world's {@link SavedValueTable}, and
 * back. {@link #loadWorld} merges the property definitions of the registered blocks into the world's table, so the
 * table has a number for each value of a state.
 */
public final class SavedValueNumbers {

    // the numbers of the loaded world. The server thread writes the field before a section of the world loads or saves
    private static volatile SavedValueNumbers current = new SavedValueNumbers(new SavedValueTable(), false);

    private final SavedValueTable table;
    private final boolean hasTableGrown;
    private final Map<Block, BlockNumbering> numberingByBlock = new IdentityHashMap<>();
    // the blocks with a logged reset of saved values
    private final Set<Block> resetBlocks = ConcurrentHashMap.newKeySet();

    private SavedValueNumbers(SavedValueTable table, boolean hasTableGrown) {
        this.table = table;
        this.hasTableGrown = hasTableGrown;
    }

    /**
     * Merges the definitions of the registered blocks into the table of {@code tableTag}, and converts the saved values
     * of later section loads and saves with the result. An empty tag reads as an empty table.
     */
    public static void loadWorld(NBTTagCompound tableTag) {
        SavedValueTable table = SavedValueTable.readNbt(tableTag);
        Map<Block, Map<String, List<String>>> valueNamesByBlock = new IdentityHashMap<>();
        boolean hasTableGrown = false;
        for (Object rawBlock : Block.blockRegistry) {
            Block block = (Block) rawBlock;
            PropertyDefinition definition = BlockStates.getDefinition(block);
            if (definition.hasSavedProperties()) {
                Map<String, List<String>> valueNamesByProperty = nameValues(definition);
                hasTableGrown |= table.merge(Block.blockRegistry.getNameForObject(block), valueNamesByProperty);
                valueNamesByBlock.put(block, valueNamesByProperty);
            }
        }
        SavedValueNumbers numbers = new SavedValueNumbers(table, hasTableGrown);
        for (Map.Entry<Block, Map<String, List<String>>> entry : valueNamesByBlock.entrySet()) {
            String blockName = Block.blockRegistry.getNameForObject(entry.getKey());
            numbers.numberingByBlock
                .put(entry.getKey(), new BlockNumbering(entry.getValue(), table.getProperties(blockName)));
        }
        current = numbers;
    }

    /** Drops the table of the loaded world. */
    public static void unloadWorld() {
        current = new SavedValueNumbers(new SavedValueTable(), false);
    }

    public static NBTTagCompound writeTable() {
        return current.table.writeNbt();
    }

    /** Returns whether {@link #loadWorld} added a property or a value to the world's table. */
    public static boolean hasTableGrown() {
        return current.hasTableGrown;
    }

    /**
     * Returns the world number of each property of the table, for a state with saved properties.
     *
     * @throws IllegalStateException if the loaded world's table doesn't list the block
     */
    public static int[] numberSavedValues(BlockState state) {
        return current.findNumbering(state)
            .numberValues(findValueIndexes(state));
    }

    /**
     * Returns {@code state} with the saved values of {@code savedNumbers}. A property without a number gets the default
     * value. A property without the value of the number gets the default value too, and the first such reset of each
     * block is logged. A property whose number the table doesn't have is reset the same way.
     *
     * @throws IllegalArgumentException if a number is below {@link BlockNumbering#ABSENT}
     * @throws IllegalStateException    if the loaded world's table doesn't list the block
     */
    public static BlockState readSavedValues(BlockState state, int[] savedNumbers) {
        SavedValueNumbers numbers = current;
        int[] valueIndexes = findValueIndexes(state);
        if (!numbers.findNumbering(state)
            .readNumbers(savedNumbers, valueIndexes)) {
            numbers.logReset(state.getBlock());
        }
        List<SavedProperty<?>> savedProperties = state.getDefinition()
            .getSavedProperties();
        Object[] savedValues = new Object[valueIndexes.length];
        for (int i = 0; i < savedValues.length; i++) {
            savedValues[i] = savedProperties.get(i)
                .getValues()
                .get(valueIndexes[i]);
        }
        return BlockStates.getState(state.getBlock(), state.getMetadata(), savedValues);
    }

    private static Map<String, List<String>> nameValues(PropertyDefinition definition) {
        Map<String, List<String>> valueNamesByProperty = new LinkedHashMap<>();
        for (SavedProperty<?> property : definition.getSavedProperties()) {
            valueNamesByProperty.put(property.getName(), nameValues(property));
        }
        return valueNamesByProperty;
    }

    private static <T> List<String> nameValues(SavedProperty<T> property) {
        List<String> valueNames = new ArrayList<>();
        for (T value : property.getValues()) {
            valueNames.add(property.getValueName(value));
        }
        return valueNames;
    }

    private BlockNumbering findNumbering(BlockState state) {
        BlockNumbering numbering = numberingByBlock.get(state.getBlock());
        if (numbering == null) {
            throw new IllegalStateException(
                "World table without block " + Block.blockRegistry.getNameForObject(state.getBlock())
                    + " (expected each block with saved properties after the world loads)");
        }
        return numbering;
    }

    private static int[] findValueIndexes(BlockState state) {
        List<SavedProperty<?>> savedProperties = state.getDefinition()
            .getSavedProperties();
        int[] valueIndexes = new int[savedProperties.size()];
        for (int i = 0; i < valueIndexes.length; i++) {
            SavedProperty<?> property = savedProperties.get(i);
            valueIndexes[i] = property.indexOf(state.get(property));
        }
        return valueIndexes;
    }

    private void logReset(Block block) {
        if (resetBlocks.add(block)) {
            Palettized.LOG.warn(
                "savedvalues.reset block={} defined={}",
                Block.blockRegistry.getNameForObject(block),
                nameValues(BlockStates.getDefinition(block)));
        }
    }
}
