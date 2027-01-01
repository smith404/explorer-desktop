// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.util.List;

/**
 * Asks for figures calculated over a whole result.
 *
 * @param groupBy columns to group by; none gives a single row
 * @param limit most rows to return
 * @param filters rows to include; every filter must match
 */
public record Summary(List<String> groupBy, List<Measure> measures, int limit, List<Filter> filters) {

    /** How the values in a group are combined. */
    public enum Function { SUM, AVERAGE, MIN, MAX, COUNT, DISTINCT }

    /** One calculated column. */
    public record Measure(Function function, String column) {

        /** @param text a function and column, such as {@code SUM:amount} */
        public static Measure parse(String text) {
            String[] parts = text.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("A measure needs a function and a column");
            }
            try {
                return new Measure(Function.valueOf(parts[0]), parts[1]);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown function: " + parts[0], e);
            }
        }
    }
}
