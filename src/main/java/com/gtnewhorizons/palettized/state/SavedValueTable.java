package com.gtnewhorizons.palettized.state;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

/**
 * Lists the names of each block's saved properties, and the names of each property's values, in the order a world first
 * had them. The position of a value in the list is the value's world number. The table only grows, so a number in a
 * saved chunk keeps the meaning.
 */
final class SavedValueTable {

    private static final String PROPERTY_NAME_TAG = "name";
    private static final String VALUE_NAMES_TAG = "values";
    private static final int STRING_TAG = 8;
    private static final int COMPOUND_TAG = 10;

    private final SortedMap<String, List<TableProperty>> propertiesByBlock = new TreeMap<>();

    /** Reads the table that {@link #writeNbt} wrote. A tag of another type in the table reads as an empty list. */
    static SavedValueTable readNbt(NBTTagCompound tableTag) {
        SavedValueTable table = new SavedValueTable();
        for (Object rawBlockName : tableTag.func_150296_c()) {
            String blockName = (String) rawBlockName;
            NBTTagList propertyTags = tableTag.getTagList(blockName, COMPOUND_TAG);
            List<TableProperty> properties = new ArrayList<>();
            for (int i = 0; i < propertyTags.tagCount(); i++) {
                NBTTagCompound propertyTag = propertyTags.getCompoundTagAt(i);
                NBTTagList valueTags = propertyTag.getTagList(VALUE_NAMES_TAG, STRING_TAG);
                TableProperty property = new TableProperty(propertyTag.getString(PROPERTY_NAME_TAG));
                for (int j = 0; j < valueTags.tagCount(); j++) {
                    property.valueNames.add(valueTags.getStringTagAt(j));
                }
                properties.add(property);
            }
            table.propertiesByBlock.put(blockName, properties);
        }
        return table;
    }

    NBTTagCompound writeNbt() {
        NBTTagCompound tableTag = new NBTTagCompound();
        for (Map.Entry<String, List<TableProperty>> entry : propertiesByBlock.entrySet()) {
            NBTTagList propertyTags = new NBTTagList();
            for (TableProperty property : entry.getValue()) {
                NBTTagList valueTags = new NBTTagList();
                for (String valueName : property.valueNames) {
                    valueTags.appendTag(new NBTTagString(valueName));
                }
                NBTTagCompound propertyTag = new NBTTagCompound();
                propertyTag.setString(PROPERTY_NAME_TAG, property.name);
                propertyTag.setTag(VALUE_NAMES_TAG, valueTags);
                propertyTags.appendTag(propertyTag);
            }
            tableTag.setTag(entry.getKey(), propertyTags);
        }
        return tableTag;
    }

    /**
     * Appends each property and value of {@code valueNamesByProperty} that the table doesn't list for the block, in
     * the map's order. Returns true if the table grew.
     */
    boolean merge(String blockName, Map<String, List<String>> valueNamesByProperty) {
        List<TableProperty> properties = propertiesByBlock.computeIfAbsent(blockName, name -> new ArrayList<>());
        boolean hasGrown = false;
        for (Map.Entry<String, List<String>> entry : valueNamesByProperty.entrySet()) {
            TableProperty property = findProperty(properties, entry.getKey());
            if (property == null) {
                property = new TableProperty(entry.getKey());
                properties.add(property);
                hasGrown = true;
            }
            Set<String> knownNames = new HashSet<>(property.valueNames);
            for (String valueName : entry.getValue()) {
                if (knownNames.add(valueName)) {
                    property.valueNames.add(valueName);
                    hasGrown = true;
                }
            }
        }
        return hasGrown;
    }

    /** Returns the properties of the block in world order, or an empty list for a block that the table doesn't list. */
    List<TableProperty> getProperties(String blockName) {
        List<TableProperty> properties = propertiesByBlock.get(blockName);
        return properties != null ? Collections.unmodifiableList(properties) : Collections.emptyList();
    }

    @Nullable
    private static TableProperty findProperty(List<TableProperty> properties, String name) {
        for (TableProperty property : properties) {
            if (property.name.equals(name)) {
                return property;
            }
        }
        return null;
    }

    /** Lists the value names of one saved property in world order. */
    static final class TableProperty {

        private final String name;
        private final List<String> valueNames = new ArrayList<>();

        private TableProperty(String name) {
            this.name = name;
        }

        String getName() {
            return name;
        }

        List<String> getValueNames() {
            return Collections.unmodifiableList(valueNames);
        }
    }
}
