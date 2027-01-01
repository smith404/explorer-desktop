// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.util.List;

/** The interface of a tool: widgets on a grid of {@value #COLUMNS} columns. */
public record PageSpec(List<WidgetSpec> widgets) {

    public static final int COLUMNS = 12;

    public PageSpec {
        widgets = widgets == null ? List.of() : List.copyOf(widgets);
    }
}
