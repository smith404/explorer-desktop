// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.engine.model.InputType;
import com.explorerdesktop.engine.model.TableValue;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

/** Rows that a query can read: an earlier step's result, or a table the user filled in. */
public record QueryTable(List<Field> columns, List<Map<String, Object>> rows) {

    /** Rows that one query can take from an earlier step. */
    public static final int MAX_ROWS = 50_000;
    /** Longest text SQL Server keeps when it unpacks a value. */
    private static final int MAX_TEXT = 4_000;
    private static final String TEXT = "NVARCHAR(4000)";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A column and the SQL Server type its values are read as. */
    public record Field(String name, String sqlType) {

        public boolean isNumber() {
            return sqlType.equals("BIGINT") || sqlType.equals("FLOAT") || sqlType.startsWith("DECIMAL");
        }
    }

    /** The values of one column. */
    public record Values(Field column, List<Object> items) {

        QueryTable asTable() {
            return new QueryTable(List.of(column), items.stream().map(v -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put(column.name(), v);
                return row;
            }).toList());
        }
    }

    public static QueryTable of(TableValue table) {
        List<Field> columns = Stream.concat(Stream.of(new Field(TableValue.KEY, TEXT)),
                table.columns().stream().map(c -> new Field(c.name(), sqlType(c.type())))).toList();
        return new QueryTable(columns, table.rows());
    }

    /** @param rows values as read from a stored result */
    public static QueryTable of(List<Column> columns, List<Map<String, Object>> rows) {
        List<Map<String, Object>> usable = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> copy = new LinkedHashMap<>();
            row.forEach((name, value) -> copy.put(name, simple(value)));
            usable.add(copy);
        }
        return new QueryTable(columns.stream().map(c -> new Field(c.name(), sqlType(c))).toList(), usable);
    }

    /** Leaves only the types that inputs also have, plus date and time. */
    private static Object simple(Object value) {
        return switch (value) {
            case null -> null;
            case Double number when number.isNaN() || number.isInfinite() -> null;
            case Integer number -> number.longValue();
            case Long number -> number;
            case Number number -> new BigDecimal(number.toString());
            case LocalDateTime time when time.toLocalTime().equals(LocalTime.MIDNIGHT) -> time.toLocalDate();
            default -> value;
        };
    }

    private static String sqlType(InputType type) {
        return switch (type) {
            case INTEGER -> "BIGINT";
            case DECIMAL -> "DECIMAL(38, 10)";
            case DATE -> "DATE";
            case BOOLEAN -> "BIT";
            default -> TEXT;
        };
    }

    private static String sqlType(Column column) {
        return switch (column.type()) {
            case LONG -> "BIGINT";
            case DECIMAL -> "DECIMAL(38, " + column.scale() + ")";
            case DOUBLE -> "FLOAT";
            case BOOLEAN -> "BIT";
            case DATE -> "DATE";
            case TIMESTAMP -> "DATETIME2(6)";
            case STRING -> TEXT;
        };
    }

    public Values column(String name) {
        Field field = columns.stream().filter(c -> c.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no column '%s'. The columns are: %s"
                        .formatted(name, columns.stream().map(Field::name).collect(Collectors.joining(", ")))));
        return new Values(field, rows.stream().map(r -> r.get(name)).toList());
    }

    /** Every value, packed so that SQL Server takes the whole table as one parameter. */
    String toJson() {
        List<List<Object>> packed = rows.stream().map(row -> columns.stream().map(c -> packed(c, row.get(c.name()))).toList()).toList();
        return JSON.writeValueAsString(packed);
    }

    private static Object packed(Field column, Object value) {
        if (value instanceof String text && text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("Column '%s' has text that is too long to use in a query".formatted(column.name()));
        }
        return value instanceof Number || value instanceof Boolean || value == null ? value : value.toString();
    }

    /** What reads the packed values back, after the parameter: {@code WITH ([code] NVARCHAR(4000) '$[0]', ...)}. */
    String sqlColumns() {
        List<String> parts = new ArrayList<>();
        for (Field column : columns) {
            parts.add("%s %s '$[%d]'".formatted(QueryName.column(column.name()), column.sqlType(), parts.size()));
        }
        return " WITH (" + String.join(", ", parts) + ")";
    }
}
