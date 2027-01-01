// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Gives every column a non-blank name that is unique, ignoring case. */
public final class ColumnNames {

    private ColumnNames() {
    }

    public static List<String> unique(List<String> labels) {
        Set<String> used = new HashSet<>();
        List<String> names = new ArrayList<>(labels.size());
        for (int i = 0; i < labels.size(); i++) {
            String label = labels.get(i);
            String base = label == null || label.isBlank() ? "column" + (i + 1) : label;
            String name = base;
            for (int n = 2; !used.add(name.toLowerCase(Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            names.add(name);
        }
        return names;
    }
}
