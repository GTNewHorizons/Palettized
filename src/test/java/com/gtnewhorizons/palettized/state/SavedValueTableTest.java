package com.gtnewhorizons.palettized.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.gtnewhorizons.palettized.state.SavedValueTable.TableProperty;

/**
 * Checks that {@link SavedValueTable} only appends, and that {@link BlockNumbering} reads world numbers back as the
 * values of the same names after a mod adds, removes or reorders properties and values.
 */
class SavedValueTableTest {

    private static final long SEED = 1;
    private static final int TRIALS = 300;
    private static final String BLOCK = "mod:block";
    private static final List<String> VALUE_NAMES = Arrays.asList("x", "y");

    @Test
    void mergeOnlyAppends() {
        Random random = new Random(SEED);
        for (int trial = 0; trial < TRIALS; trial++) {
            SavedValueTable table = new SavedValueTable();
            for (int merge = 0; merge < 4; merge++) {
                Map<String, List<String>> before = copyTable(table);
                Map<String, List<String>> definition = generateDefinition(random);
                boolean hasGrown = table.merge(BLOCK, definition);
                Map<String, List<String>> after = copyTable(table);
                assertEquals(
                    new ArrayList<>(before.keySet()),
                    new ArrayList<>(after.keySet()).subList(0, before.size()));
                for (Map.Entry<String, List<String>> entry : before.entrySet()) {
                    List<String> valueNames = after.get(entry.getKey());
                    assertEquals(
                        entry.getValue(),
                        valueNames.subList(
                            0,
                            entry.getValue()
                                .size()));
                }
                for (Map.Entry<String, List<String>> entry : definition.entrySet()) {
                    assertTrue(
                        after.get(entry.getKey())
                            .containsAll(entry.getValue()));
                }
                assertEquals(!before.equals(after), hasGrown);
                assertFalse(table.merge(BLOCK, definition));
                assertEquals(
                    new ArrayList<>(after.entrySet()),
                    new ArrayList<>(copyTable(SavedValueTable.readNbt(table.writeNbt())).entrySet()));
            }
        }
    }

    /**
     * A value keeps its name across a change of the definition. A property that the old definition lacks keeps its
     * default, and so does a value that the new definition lacks. The table can list properties from before the old
     * definition.
     */
    @Test
    void numbersOfAnOldDefinitionReadByName() {
        Random random = new Random(SEED);
        List<Map<String, List<String>>> earliestDefinitions = new ArrayList<>();
        List<Map<String, List<String>>> oldDefinitions = new ArrayList<>();
        List<Map<String, List<String>>> newDefinitions = new ArrayList<>();
        earliestDefinitions.add(Collections.emptyMap());
        oldDefinitions.add(Collections.singletonMap("a", Arrays.asList("x", "y")));
        newDefinitions.add(Collections.singletonMap("b", Collections.singletonList("z")));
        for (int trial = 0; trial < TRIALS; trial++) {
            Map<String, List<String>> definition = generateDefinition(random);
            earliestDefinitions.add(trial % 2 == 0 ? Collections.emptyMap() : generateDefinition(random));
            oldDefinitions.add(definition);
            newDefinitions.add(trial % 10 == 0 ? definition : generateDefinition(random));
        }
        for (int caseIndex = 0; caseIndex < oldDefinitions.size(); caseIndex++) {
            Map<String, List<String>> oldDefinition = oldDefinitions.get(caseIndex);
            Map<String, List<String>> newDefinition = newDefinitions.get(caseIndex);
            SavedValueTable table = new SavedValueTable();
            table.merge(BLOCK, earliestDefinitions.get(caseIndex));
            table.merge(BLOCK, oldDefinition);
            BlockNumbering oldNumbering = new BlockNumbering(oldDefinition, table.getProperties(BLOCK));
            int[] oldIndexes = pickValueIndexes(random, oldDefinition);
            int[] savedNumbers = oldNumbering.numberValues(oldIndexes);
            table.merge(BLOCK, newDefinition);
            BlockNumbering newNumbering = new BlockNumbering(newDefinition, table.getProperties(BLOCK));
            int[] defaults = pickValueIndexes(random, newDefinition);
            int[] readIndexes = defaults.clone();
            boolean isComplete = newNumbering.readNumbers(savedNumbers, readIndexes);

            List<String> oldNames = new ArrayList<>(oldDefinition.keySet());
            List<String> newNames = new ArrayList<>(newDefinition.keySet());
            boolean expectedComplete = true;
            for (int i = 0; i < newNames.size(); i++) {
                int oldIndex = oldNames.indexOf(newNames.get(i));
                List<String> newValues = newDefinition.get(newNames.get(i));
                int expected = defaults[i];
                if (oldIndex >= 0) {
                    String valueName = oldDefinition.get(oldNames.get(oldIndex))
                        .get(oldIndexes[oldIndex]);
                    if (newValues.contains(valueName)) {
                        expected = newValues.indexOf(valueName);
                    } else {
                        expectedComplete = false;
                    }
                }
                assertEquals(expected, readIndexes[i]);
            }
            assertEquals(expectedComplete, isComplete);
        }
    }

    @Test
    void numbersOutsideTheTableKeepTheDefault() {
        final int DEFAULT = 1;
        BlockNumbering numbering = numberOneProperty();
        Random random = new Random(SEED);
        for (int trial = 0; trial < TRIALS; trial++) {
            int number = trial == 0 ? VALUE_NAMES.size() : VALUE_NAMES.size() + random.nextInt(Short.MAX_VALUE);
            int[] valueIndexes = { DEFAULT };
            assertFalse(numbering.readNumbers(new int[] { number }, valueIndexes));
            assertEquals(DEFAULT, valueIndexes[0]);
        }
        int[] valueIndexes = { DEFAULT };
        assertFalse(numbering.readNumbers(new int[] { 0, 0 }, valueIndexes));
        assertEquals(0, valueIndexes[0]);
    }

    @Test
    void numberBelowAbsentThrows() {
        BlockNumbering numbering = numberOneProperty();
        int[] damagedNumbers = { BlockNumbering.ABSENT - 1 };
        assertThrows(IllegalArgumentException.class, () -> numbering.readNumbers(damagedNumbers, new int[1]));
    }

    private static BlockNumbering numberOneProperty() {
        SavedValueTable table = new SavedValueTable();
        Map<String, List<String>> definition = Collections.singletonMap("a", VALUE_NAMES);
        table.merge(BLOCK, definition);
        return new BlockNumbering(definition, table.getProperties(BLOCK));
    }

    /** Picks properties and values from small pools of names, so two definitions share some names. */
    private static Map<String, List<String>> generateDefinition(Random random) {
        final int PROPERTY_POOL = 5;
        final int VALUE_POOL = 6;
        Map<String, List<String>> definition = new LinkedHashMap<>();
        for (String property : pickNames(random, "p", PROPERTY_POOL)) {
            definition.put(property, pickNames(random, "v", VALUE_POOL));
        }
        return definition;
    }

    /** Returns 1 to {@code pool} distinct names in random order. */
    private static List<String> pickNames(Random random, String prefix, int pool) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < pool; i++) {
            names.add(prefix + i);
        }
        Collections.shuffle(names, random);
        return new ArrayList<>(names.subList(0, 1 + random.nextInt(pool)));
    }

    private static int[] pickValueIndexes(Random random, Map<String, List<String>> definition) {
        int[] valueIndexes = new int[definition.size()];
        int i = 0;
        for (List<String> valueNames : definition.values()) {
            valueIndexes[i++] = random.nextInt(valueNames.size());
        }
        return valueIndexes;
    }

    private static Map<String, List<String>> copyTable(SavedValueTable table) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        for (TableProperty property : table.getProperties(BLOCK)) {
            copy.put(property.getName(), new ArrayList<>(property.getValueNames()));
        }
        return copy;
    }
}
