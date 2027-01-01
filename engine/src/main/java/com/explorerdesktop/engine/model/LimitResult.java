// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * How a run did against one limit.
 *
 * @param breaches how many values are past the limit
 * @param warnings how many values are close to it
 * @param worst the values furthest past the limit or closest to it, worst first
 * @param problem why some or all of it could not be judged, or null
 */
public record LimitResult(String name, String step, Outcome outcome, BigDecimal limit, LimitSpec.Rule rule, int breaches, int warnings, List<Value> worst, String problem) {

    private static final int SHOWN = 10;

    /** From best to worst. Something that could not be judged is never shown as passed. */
    public enum Outcome { PASSED, WARNING, UNKNOWN, BREACHED }

    /** @param group the value it is for, or null for the whole result */
    public record Value(String group, String value) {
    }

    private record Judged(String group, BigDecimal value) {
    }

    /** @param rows the group, if the limit has groups, followed by the value */
    public static LimitResult of(LimitSpec limit, List<List<Object>> rows) {
        List<Judged> values = new ArrayList<>();
        int blank = 0;
        for (List<Object> row : rows) {
            BigDecimal value = number(row.getLast());
            if (value == null) {
                blank++;
            } else {
                values.add(new Judged(limit.hasGroups() ? String.valueOf(row.getFirst() == null ? "(blank)" : row.getFirst()) : null, value));
            }
        }
        int breaches = (int) values.stream().filter(v -> !limit.allows(v.value())).count();
        int warnings = (int) values.stream().filter(v -> limit.isClose(v.value())).count();
        Comparator<Judged> order = Comparator.comparing(Judged::value);
        List<Value> worst = values.stream().sorted(limit.rule() == LimitSpec.Rule.AT_MOST ? order.reversed() : order).limit(SHOWN)
                .map(v -> new Value(v.group(), InputValues.text(v.value()))).toList();
        String problem = values.isEmpty() ? "There is nothing to check" : blank > 0 ? "%,d without a number".formatted(blank) : null;
        Outcome outcome = breaches > 0 ? Outcome.BREACHED : problem != null ? Outcome.UNKNOWN : warnings > 0 ? Outcome.WARNING : Outcome.PASSED;
        return new LimitResult(limit.name(), limit.step(), outcome, limit.limit(), limit.rule(), breaches, warnings, worst, problem);
    }

    public static LimitResult unknown(LimitSpec limit, String problem) {
        return new LimitResult(limit.name(), limit.step(), Outcome.UNKNOWN, limit.limit(), limit.rule(), 0, 0, List.of(), problem);
    }

    private static BigDecimal number(Object value) {
        try {
            return value == null ? null : new BigDecimal(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
