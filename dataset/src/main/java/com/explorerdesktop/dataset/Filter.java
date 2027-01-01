// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Keeps the rows that have one of some values in a column.
 *
 * @param values the values as text; null keeps rows without a value
 */
public record Filter(String column, List<String> values) {

    public Filter {
        // List.copyOf does not accept null values.
        values = values == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(values));
    }
}
