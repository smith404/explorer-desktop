// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.util.List;

/**
 * Describes a shared list of choices. The choices are either typed in ({@code items}) or come from the last step.
 *
 * @param groupColumn optional column that groups choices, such as the region of a country
 * @param refreshHours how old loaded choices can get before they are loaded again; null means only on request
 */
public record ListSpec(List<Item> items, String valueColumn, String labelColumn, String groupColumn, Integer refreshHours) {

    /** One choice. */
    public record Item(String value, String label, String group) {
    }

    public ListSpec {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
