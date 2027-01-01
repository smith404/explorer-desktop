// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The appearance settings that the browser understands. Anything else would be ignored without a word. */
final class WidgetOptions {

    private static final Set<String> TEXTS = Set.of("text", "x", "split", "column", "prefix", "suffix", "clickColumn", "clickInput");
    private static final Set<String> SWITCHES = Set.of("heading", "stacked", "horizontal", "clickRun", "folds", "closed");
    private static final Set<String> LISTS = Set.of("tabs", "y");
    private static final Set<String> NUMBERS = Set.of("decimals", "low", "high", "alert");
    private static final Map<String, Set<String>> CHOICES = Map.of(
            "kind", Set.of("bar", "line", "area", "pie", "scatter", "waterfall", "treemap", "heatmap", "pivot"),
            "calculation", Set.of("SUM", "AVERAGE", "MIN", "MAX", "COUNT", "DISTINCT"),
            "order", Set.of("x", "largest"), "display", Set.of("slider", "stepper", "checkbox", "switch", "dropdown", "buttons", "segments", "area"), "click", Set.of("filter", "input"),
            "look", Set.of("note", "warning", "line"));

    private WidgetOptions() {
    }

    static List<String> problems(WidgetSpec widget) {
        List<String> problems = new ArrayList<>();
        widget.options().forEach((name, value) -> {
            String problem = value == null ? null : problem(name, value);
            if (problem != null) {
                problems.add(problem);
            }
        });
        return problems;
    }

    private static String problem(String name, Object value) {
        if (CHOICES.containsKey(name)) {
            return CHOICES.get(name).contains(value) ? null : "has option '" + name + "' that is not one of " + String.join(", ", new TreeSet<>(CHOICES.get(name)));
        }
        if (TEXTS.contains(name)) {
            return value instanceof String ? null : wrong(name, "text");
        }
        if (SWITCHES.contains(name)) {
            return value instanceof Boolean ? null : wrong(name, "true or false");
        }
        if (NUMBERS.contains(name)) {
            return value instanceof Number ? null : wrong(name, "a number");
        }
        if (LISTS.contains(name)) {
            return value instanceof List<?> list && list.stream().allMatch(String.class::isInstance) ? null : wrong(name, "a list of texts");
        }
        return "has an unknown option '" + name + "'";
    }

    private static String wrong(String name, String expected) {
        return "needs " + expected + " for option '" + name + "'";
    }
}
