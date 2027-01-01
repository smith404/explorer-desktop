// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Turns submitted values into typed input values: a single value, a list, or a {@link TableValue}. */
public final class InputValues {

    public static final int MAX_VALUES = 5_000;
    /** What SQL Server can hold. */
    private static final int MAX_DIGITS = 38;
    private static final int MAX_TEXT = 10_000;

    private InputValues() {
    }

    /**
     * Converts all values, applying defaults. Optional single inputs without a value are null.
     *
     * @throws IllegalArgumentException if a value is missing, unknown or badly formed
     */
    public static Map<String, Object> parse(List<InputSpec> specs, Map<String, ?> submitted) {
        for (String name : submitted.keySet()) {
            if (specs.stream().noneMatch(s -> s.name().equals(name))) {
                throw new IllegalArgumentException("Unknown input: " + name);
            }
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (InputSpec spec : specs) {
            if (spec.type() != InputType.TABLE) {
                values.put(spec.name(), value(spec, submitted.get(spec.name())));
            }
        }
        for (InputSpec spec : specs) {
            if (spec.type() == InputType.TABLE) {
                values.put(spec.name(), table(spec, submitted.get(spec.name()), values.get(spec.parent())));
            }
        }
        return values;
    }

    /** The form used to compare a value with a list and to send it to other services. */
    public static String text(Object value) {
        return switch (value) {
            case null -> null;
            case BigDecimal number -> number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
            default -> value.toString();
        };
    }

    /**
     * Reads a number. A short text such as 1e999999999 would otherwise fill the memory when it is written out.
     *
     * @throws NumberFormatException if it is not a number, or has too many digits
     */
    public static BigDecimal number(String text) {
        String digits = text.trim();
        BigDecimal number = digits.length() > MAX_DIGITS * 2 ? null : new BigDecimal(digits);
        if (!fits(number)) {
            throw new NumberFormatException("A number can have at most %d digits".formatted(MAX_DIGITS));
        }
        return number;
    }

    static boolean fits(BigDecimal number) {
        return number != null && number.precision() <= MAX_DIGITS && number.scale() <= MAX_DIGITS && (long) number.precision() - number.scale() <= MAX_DIGITS;
    }

    private static Object value(InputSpec spec, Object submitted) {
        List<Object> values = split(spec, isEmpty(submitted) ? spec.defaultValue() : submitted).stream()
                .map(v -> convert(spec, v)).distinct().toList();
        if (values.isEmpty() && spec.required()) {
            throw new IllegalArgumentException("Input '" + spec.name() + "' is required");
        }
        if (values.size() > MAX_VALUES) {
            throw new IllegalArgumentException("Input '%s' can have at most %,d values".formatted(spec.name(), MAX_VALUES));
        }
        if (spec.multiple()) {
            return values;
        }
        return values.isEmpty() ? null : values.getFirst();
    }

    private static boolean isEmpty(Object value) {
        return value == null || (value instanceof String text && text.isBlank())
                || (value instanceof Collection<?> list && list.isEmpty());
    }

    private static List<String> split(InputSpec spec, Object value) {
        return switch (value) {
            case null -> List.of();
            case Collection<?> list when spec.multiple() -> list.stream().map(InputValues::single).toList();
            case String text when spec.multiple() ->
                Stream.of(text.split(",")).map(String::trim).filter(v -> !v.isEmpty()).toList();
            default -> single(value).isBlank() ? List.of() : List.of(single(value));
        };
    }

    private static String single(Object value) {
        return switch (value) {
            case String text -> text;
            case Number number -> number(number.toString()).toPlainString();
            case Boolean bool -> bool.toString();
            case null, default -> throw new IllegalArgumentException("Expected a single value");
        };
    }

    /** One row for each value of the parent input; rows the user did not fill in get the default. */
    private static TableValue table(InputSpec spec, Object submitted, Object parent) {
        Map<String, Map<?, ?>> given = new LinkedHashMap<>();
        if (submitted instanceof Collection<?> rows) {
            for (Object row : rows) {
                if (!(row instanceof Map<?, ?> cells) || cells.get(TableValue.KEY) == null) {
                    throw new IllegalArgumentException("Input '" + spec.name() + "' needs a key in every row");
                }
                given.put(single(cells.get(TableValue.KEY)), cells);
            }
        } else if (!isEmpty(submitted)) {
            throw new IllegalArgumentException("Input '" + spec.name() + "' needs a list of rows");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object key : parent instanceof Collection<?> keys ? keys : List.of()) {
            rows.add(row(spec, text(key), given.remove(text(key))));
        }
        if (!given.isEmpty()) {
            throw new IllegalArgumentException("Input '%s' has a row for '%s', which is not chosen in '%s'"
                    .formatted(spec.name(), given.keySet().iterator().next(), spec.parent()));
        }
        return new TableValue(spec.columns(), rows);
    }

    private static Map<String, Object> row(InputSpec spec, String key, Map<?, ?> cells) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put(TableValue.KEY, key);
        spec.columns().forEach(c -> row.put(c.name(), value(c.asInput(), cells == null ? null : cells.get(c.name()))));
        return row;
    }

    static Object convert(InputSpec spec, String text) {
        try {
            return switch (spec.type()) {
                case TEXT -> shortEnough(spec, text);
                case INTEGER -> inRange(spec, Long.valueOf(text.trim()));
                case DECIMAL -> inRange(spec, number(text));
                case DATE -> LocalDate.parse(text.trim());
                case BOOLEAN -> toBoolean(text.trim());
                case TABLE -> throw new IllegalArgumentException("A table cannot have a default value");
            };
        } catch (NumberFormatException | DateTimeParseException e) {
            throw new IllegalArgumentException("Input '%s' needs a valid %s".formatted(spec.name(),
                    spec.type() == InputType.DATE ? "date (YYYY-MM-DD)" : "number"), e);
        }
    }

    private static String shortEnough(InputSpec spec, String text) {
        if (text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("Input '%s' can have at most %,d characters".formatted(spec.name(), MAX_TEXT));
        }
        return text;
    }

    private static Number inRange(InputSpec spec, Number value) {
        BigDecimal number = new BigDecimal(value.toString());
        if (spec.min() != null && number.compareTo(spec.min()) < 0) {
            throw new IllegalArgumentException("Input '%s' must be at least %s".formatted(spec.name(), text(spec.min())));
        }
        if (spec.max() != null && number.compareTo(spec.max()) > 0) {
            throw new IllegalArgumentException("Input '%s' must be at most %s".formatted(spec.name(), text(spec.max())));
        }
        return value;
    }

    private static Boolean toBoolean(String text) {
        if ("true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text)) {
            return Boolean.valueOf(text);
        }
        throw new IllegalArgumentException("Expected true or false but got '" + text + "'");
    }
}
