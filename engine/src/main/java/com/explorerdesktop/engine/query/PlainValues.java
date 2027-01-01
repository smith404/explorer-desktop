// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.TableValue;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Writes values the way people read them in a document. */
public final class PlainValues {

    private static final Locale LANGUAGE = Locale.UK;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", LANGUAGE);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", LANGUAGE);
    /** More than this in one place is nearly always a column that should have been repeated row by row. */
    private static final int MAX_JOINED = 200;

    private PlainValues() {
    }

    /** One value, or null if there is none. Several values become one text with commas between them. */
    public static Object single(Object value) {
        return switch (value) {
            case Collection<?> list -> joined(List.copyOf(list));
            case QueryTable.Values column -> joined(column.items());
            case Map<?, ?> row -> throw new IllegalArgumentException("this is a whole row. Choose one of its columns: " + names(row.keySet()));
            case TableValue table -> throw new IllegalArgumentException("this is a whole table. Repeat over it with 'for', or choose one of its columns: "
                    + names(QueryTable.of(table).columns().stream().map(QueryTable.Field::name).toList()));
            case QueryTable table -> throw new IllegalArgumentException("this is a whole result. Repeat over it with 'for', or choose one of its columns: "
                    + names(table.columns().stream().map(QueryTable.Field::name).toList()));
            case null, default -> value;
        };
    }

    private static Object joined(List<?> items) {
        if (items.size() > MAX_JOINED) {
            throw new IllegalArgumentException("there are %,d values here. Repeat over them with 'for'".formatted(items.size()));
        }
        return items.size() <= 1 ? items.stream().findFirst().orElse(null) : items.stream().map(PlainValues::text).collect(Collectors.joining(", "));
    }

    private static String names(Collection<?> names) {
        return names.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    public static String text(Object value) {
        return switch (single(value)) {
            case null -> "";
            case Boolean yes -> Boolean.TRUE.equals(yes) ? "Yes" : "No";
            case LocalDate date -> DATE.format(date);
            case LocalDateTime time -> TIME.format(time);
            case Object other -> InputValues.text(other);
        };
    }

    /** @param pattern such as {@code #,##0.00} for a number, or {@code d MMMM yyyy} for a date */
    public static String formatted(Object value, String pattern) {
        Object one = single(value);
        try {
            return switch (one) {
                case null -> "";
                case Number number -> number(number, pattern);
                case TemporalAccessor time -> DateTimeFormatter.ofPattern(pattern, LANGUAGE).format(time);
                default -> throw new IllegalArgumentException("only numbers and dates can have a format, and this is '" + text(one) + "'");
            };
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("the format '" + pattern + "' does not suit a date", e);
        }
    }

    private static String number(Number number, String pattern) {
        DecimalFormat format = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(LANGUAGE));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(new BigDecimal(number.toString()));
    }

    /** Adds up a column, leaving out empty values. */
    public static Object sum(Object value) {
        List<?> items = switch (value) {
            case null -> List.of();
            case Collection<?> list -> List.copyOf(list);
            case QueryTable.Values column -> column.items();
            default -> throw new IllegalArgumentException("only a column can be added up");
        };
        BigDecimal total = BigDecimal.ZERO;
        for (Object item : items) {
            if (item instanceof Number number) {
                total = total.add(new BigDecimal(number.toString()));
            } else if (item != null) {
                throw new IllegalArgumentException("only numbers can be added up, and this has '" + text(item) + "'");
            }
        }
        return total;
    }
}
