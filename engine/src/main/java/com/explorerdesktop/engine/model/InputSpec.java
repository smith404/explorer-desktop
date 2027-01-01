// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * A value the user supplies when running a tool.
 *
 * @param multiple the user can give several values
 * @param defaultValue starting value; several values are separated by commas
 * @param initial which list values are chosen at first, when there is no default value
 * @param list name of the shared list that values must come from
 * @param parent for a list, the input whose choices narrow it by group; for a table, the input that supplies its rows
 * @param columns the columns of a table, after its key
 */
public record InputSpec(String name, String label, String help, InputType type, boolean required, boolean multiple,
        String defaultValue, Initial initial, BigDecimal min, BigDecimal max, String list, String parent,
        List<TableColumn> columns) {

    /** Which list values a form starts with. */
    public enum Initial { FIRST, LATEST, ALL }

    /** A column that the user fills in for each row of a table. */
    public record TableColumn(String name, String label, InputType type, String defaultValue, BigDecimal min, BigDecimal max) {

        InputSpec asInput() {
            return new InputSpec(name, label, null, type, false, false, defaultValue, null, min, max, null, null, null);
        }
    }

    public InputSpec {
        columns = columns == null ? List.of() : List.copyOf(columns);
    }

    /** A single value with no list. */
    public static InputSpec simple(String name, InputType type, boolean required, String defaultValue) {
        return new InputSpec(name, name, null, type, required, false, defaultValue, null, null, null, null, null, null);
    }

    public boolean usesList() {
        return list != null && !list.isBlank();
    }

    public boolean hasParent() {
        return parent != null && !parent.isBlank();
    }
}
