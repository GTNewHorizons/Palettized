package com.gtnewhorizons.palettized.state;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.gtnewhorizons.palettized.state.SavedValueTable.TableProperty;

/**
 * Maps the saved values of one block between the value indexes of the block's property definition and the world
 * numbers of the block's {@link SavedValueTable} properties.
 */
final class BlockNumbering {

    /** The number of a table property that the definition doesn't have. */
    static final int ABSENT = -1;

    // per table property, the position of the definition's saved property, or -1 when the definition doesn't have it
    private final int[] savedIndexByTableIndex;
    // per table property, the definition's value index of each world number, or -1 when the definition doesn't have the
    // value
    private final int[][] valueIndexByNumber;
    // per saved property of the definition, the world number of each value index
    private final int[][] numberByValueIndex;
    private final int[] tableIndexBySavedIndex;

    /**
     * @param valueNamesByProperty the value names of each saved property of the definition, in definition order
     * @param tableProperties      the block's table properties, with each property and value of the definition
     * @throws IllegalArgumentException if the table lacks a property or a value of the definition
     */
    BlockNumbering(Map<String, List<String>> valueNamesByProperty, List<TableProperty> tableProperties) {
        List<String> propertyNames = new ArrayList<>(valueNamesByProperty.keySet());
        List<String> tablePropertyNames = new ArrayList<>();
        for (TableProperty property : tableProperties) {
            tablePropertyNames.add(property.getName());
        }
        savedIndexByTableIndex = mapNames(tablePropertyNames, propertyNames);
        tableIndexBySavedIndex = mapNames(propertyNames, tablePropertyNames);
        valueIndexByNumber = new int[tableProperties.size()][];
        for (int tableIndex = 0; tableIndex < valueIndexByNumber.length; tableIndex++) {
            int savedIndex = savedIndexByTableIndex[tableIndex];
            List<String> valueNames = savedIndex >= 0 ? valueNamesByProperty.get(propertyNames.get(savedIndex))
                : new ArrayList<>();
            valueIndexByNumber[tableIndex] = mapNames(
                tableProperties.get(tableIndex)
                    .getValueNames(),
                valueNames);
        }
        numberByValueIndex = new int[propertyNames.size()][];
        for (int savedIndex = 0; savedIndex < numberByValueIndex.length; savedIndex++) {
            String propertyName = propertyNames.get(savedIndex);
            int tableIndex = tableIndexBySavedIndex[savedIndex];
            if (tableIndex < 0) {
                throw rejectMissing(propertyName);
            }
            List<String> valueNames = valueNamesByProperty.get(propertyName);
            numberByValueIndex[savedIndex] = mapNames(
                valueNames,
                tableProperties.get(tableIndex)
                    .getValueNames());
            for (int valueIndex = 0; valueIndex < valueNames.size(); valueIndex++) {
                if (numberByValueIndex[savedIndex][valueIndex] < 0) {
                    throw rejectMissing(propertyName + "=" + valueNames.get(valueIndex));
                }
            }
        }
    }

    /**
     * Returns the world number of each table property, with {@link #ABSENT} for a property that the definition doesn't
     * have.
     */
    int[] numberValues(int[] valueIndexes) {
        int[] numbers = new int[savedIndexByTableIndex.length];
        for (int tableIndex = 0; tableIndex < numbers.length; tableIndex++) {
            int savedIndex = savedIndexByTableIndex[tableIndex];
            numbers[tableIndex] = savedIndex >= 0 ? numberByValueIndex[savedIndex][valueIndexes[savedIndex]] : ABSENT;
        }
        return numbers;
    }

    /**
     * Overwrites each entry of {@code valueIndexes} with the value index of the property's world number. An entry stays
     * the same when {@code savedNumbers} doesn't have a number for the property, or when the definition doesn't have
     * the value of the number. Returns false in the second case.
     *
     * @throws IllegalArgumentException if {@code savedNumbers} has more numbers than the table has properties, or a
     *                                  number that the table doesn't have
     */
    boolean readNumbers(int[] savedNumbers, int[] valueIndexes) {
        if (savedNumbers.length > savedIndexByTableIndex.length) {
            throw new IllegalArgumentException(
                "Palette value with " + savedNumbers.length
                    + " saved values (expected up to "
                    + savedIndexByTableIndex.length
                    + ")");
        }
        boolean isComplete = true;
        for (int tableIndex = 0; tableIndex < savedNumbers.length; tableIndex++) {
            int number = savedNumbers[tableIndex];
            if (number == ABSENT) {
                continue;
            }
            int[] tableValueIndexes = valueIndexByNumber[tableIndex];
            if (number < 0 || number >= tableValueIndexes.length) {
                throw new IllegalArgumentException(
                    "Saved value number " + number
                        + " (expected "
                        + ABSENT
                        + " to "
                        + (tableValueIndexes.length - 1)
                        + ")");
            }
            int savedIndex = savedIndexByTableIndex[tableIndex];
            if (savedIndex < 0) {
                continue;
            }
            int valueIndex = tableValueIndexes[number];
            if (valueIndex >= 0) {
                valueIndexes[savedIndex] = valueIndex;
            } else {
                isComplete = false;
            }
        }
        return isComplete;
    }

    /** Returns the position in {@code to} of each name of {@code from}, or -1 when {@code to} doesn't have the name. */
    private static int[] mapNames(List<String> from, List<String> to) {
        Map<String, Integer> indexByName = new HashMap<>();
        for (int i = 0; i < to.size(); i++) {
            indexByName.putIfAbsent(to.get(i), i);
        }
        int[] indexes = new int[from.size()];
        for (int i = 0; i < indexes.length; i++) {
            indexes[i] = indexByName.getOrDefault(from.get(i), -1);
        }
        return indexes;
    }

    private static IllegalArgumentException rejectMissing(String name) {
        return new IllegalArgumentException(
            "World table without " + name + " (expected each saved property and value of the definition)");
    }
}
