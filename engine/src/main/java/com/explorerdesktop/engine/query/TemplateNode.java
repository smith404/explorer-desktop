// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import java.util.List;
import java.util.Locale;

/** The parts of a template. */
sealed interface TemplateNode {

    /** Copied as it is. */
    record Text(String text) implements TemplateNode {
    }

    /** <code>{{ value }}</code> */
    record Output(Expression value, int line) implements TemplateNode {
    }

    /** One {@code if} or {@code elsif}, or an {@code else}, which has no condition. */
    record Branch(Condition condition, List<TemplateNode> body) {
    }

    /** The first branch that applies is used. */
    record Choice(List<Branch> branches, int line) implements TemplateNode {
    }

    /** <code>{% for item in list %}</code> */
    record Loop(String item, Expression list, List<TemplateNode> body, int line) implements TemplateNode {
    }

    /** <code>{% assign name = value %}</code> */
    record Assign(String name, Expression value, int line) implements TemplateNode {
    }

    /** Something with a value. */
    sealed interface Operand {
    }

    /** Text, a number, true, false or nil. */
    record Literal(Object value) implements Operand {
    }

    /** A name followed by what to take from it, such as {@code trades.region.size}. */
    record Path(String root, List<String> parts) implements Operand {

        @Override
        public String toString() {
            return parts.isEmpty() ? root : root + "." + String.join(".", parts);
        }
    }

    /** What a filter does to a value. */
    enum FilterKind {
        COLUMN, TABLE, SIZE, FIRST, LAST, DEFAULT, FORMAT, SUM;

        /** Names of columns only make sense in a query, and ways to write a value only in a document. */
        boolean suits(boolean document) {
            return switch (this) {
                case COLUMN, TABLE -> !document;
                case FORMAT, SUM -> document;
                default -> true;
            };
        }

        String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** @param argument only for {@code default} and {@code format} */
    record Filter(FilterKind kind, Operand argument) {
    }

    /** A value and the filters it goes through. */
    record Expression(Operand operand, List<Filter> filters) {

        boolean isName() {
            return filters.stream().anyMatch(f -> f.kind() == FilterKind.COLUMN || f.kind() == FilterKind.TABLE);
        }
    }

    /** {@code left operator right}, or only {@code left} to ask whether it has a value. */
    record Comparison(Operand left, String operator, Operand right) {
    }

    /** Comparisons joined by {@code and} or {@code or}. {@code negated} is for {@code unless}. */
    record Condition(List<Comparison> comparisons, boolean all, boolean negated) {
    }
}
