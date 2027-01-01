// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.util.Map;

/**
 * Something on a page.
 *
 * @param parent the panel or tabs this is inside, or null for the page itself
 * @param tab which tab of the parent this is on
 * @param input the input a form field fills in
 * @param step the step whose result is shown
 * @param options appearance settings, which only the browser uses
 */
public record WidgetSpec(String id, Type type, String parent, int tab, int x, int y, int w, int h, String title,
        String input, String step, Map<String, Object> options) {

    /** Kinds of widget. */
    public enum Type {
        INPUT, RUN, TEXT, PANEL, TABS, GRID, CHART, FIGURE, DOWNLOAD, RESET, LIMITS;

        boolean isContainer() {
            return this == PANEL || this == TABS;
        }

        boolean showsResult() {
            return this == GRID || this == CHART || this == FIGURE;
        }
    }

    boolean overlaps(WidgetSpec other) {
        return x < other.x + other.w && other.x < x + w && y < other.y + other.h && other.y < y + h;
    }

    public WidgetSpec {
        options = options == null ? Map.of() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(options));
    }
}
