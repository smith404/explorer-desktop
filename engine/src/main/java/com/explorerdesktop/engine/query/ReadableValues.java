// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.InputValues;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Writes values the way a person would type them into a query. The queries that run use parameters instead. */
final class ReadableValues {

    private ReadableValues() {
    }

    static String sql(Object value) {
        return switch (value) {
            case null -> "NULL";
            case Number number -> InputValues.text(number);
            case Boolean yes -> Boolean.TRUE.equals(yes) ? "1" : "0";
            case LocalDate date -> "'" + date + "'";
            case LocalDateTime time -> "'" + time + "'";
            default -> "N'" + value.toString().replace("'", "''") + "'";
        };
    }

    static String dax(Object value) {
        return switch (value) {
            case null -> "BLANK()";
            case Number number -> InputValues.text(number);
            case Boolean yes -> Boolean.TRUE.equals(yes) ? "TRUE()" : "FALSE()";
            case LocalDate date -> date(date);
            case LocalDateTime time -> "(" + date(time.toLocalDate()) + " + TIME(%d, %d, %d))".formatted(time.getHour(), time.getMinute(), time.getSecond());
            default -> '"' + value.toString().replace("\"", "\"\"") + '"';
        };
    }

    private static String date(LocalDate date) {
        return "DATE(%d, %d, %d)".formatted(date.getYear(), date.getMonthValue(), date.getDayOfMonth());
    }
}
