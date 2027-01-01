// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Reads rows from local Parquet, CSV and JSON files.
 *
 * <p>File and column names cannot be bound as parameters, so they are quoted with their quotes doubled. Column names
 * must also match the result's own columns. Filter values, search text, limits and offsets are always bound.
 */
@SuppressWarnings("java:S2077")
public final class DatasetReader {

    /** File formats that can be read. */
    public enum Format { PARQUET, CSV, JSON }

    /** A page request. A null {@code sortBy} keeps stored order; a blank {@code search} keeps all rows. */
    public record Query(long offset, int limit, String sortBy, boolean descending, String search, List<Filter> filters) {
    }

    /** The rows to keep, as SQL with its values. */
    private record Condition(String sql, List<String> values) {
    }

    /** A page of rows, with the number of rows that matched. */
    public record Page(List<List<Object>> rows, long total) {
    }

    private final Path workDirectory;

    public DatasetReader(Path workDirectory) {
        this.workDirectory = workDirectory;
    }

    /** Streams every row, in order, as column name to value. */
    public void forEachRow(List<Path> files, Consumer<Map<String, Object>> consumer) {
        try (Connection connection = DuckDb.open(workDirectory, true);
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT * FROM " + source(files, Format.PARQUET))) {
            ResultSetMetaData meta = rows.getMetaData();
            while (rows.next()) {
                Map<String, Object> row = LinkedHashMap.newLinkedHashMap(meta.getColumnCount());
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    row.put(meta.getColumnLabel(i), value(rows, i));
                }
                consumer.accept(row);
            }
        } catch (SQLException e) {
            throw new DatasetException("Could not read the dataset: " + e.getMessage(), e);
        }
    }

    /** Describes a Parquet file from what is in it. */
    public Manifest describe(Path file) {
        String source = source(List.of(file), Format.PARQUET);
        try (Connection connection = DuckDb.open(workDirectory);
                Statement statement = connection.createStatement();
                Statement counting = connection.createStatement();
                ResultSet none = statement.executeQuery("SELECT * FROM " + source + " LIMIT 0");
                ResultSet count = counting.executeQuery("SELECT count(*) FROM " + source)) {
            count.next();
            return new Manifest(columns(none.getMetaData()), List.of(new Part(file.getFileName().toString(), count.getLong(1), Files.size(file))));
        } catch (SQLException | IOException e) {
            throw new DatasetException("Could not read the file: " + e.getMessage(), e);
        }
    }

    /** Converts files of any supported format into a stored result. */
    public Manifest convert(List<Path> files, Format format, int rowsPerPart, PartWriter.Sink sink) {
        try (Connection connection = DuckDb.open(workDirectory, true);
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT * FROM " + source(files, format))) {
            List<Column> columns = columns(rows.getMetaData());
            try (PartWriter writer = new PartWriter(workDirectory, columns, rowsPerPart, sink)) {
                Object[] row = new Object[columns.size()];
                while (rows.next()) {
                    for (int i = 0; i < row.length; i++) {
                        row[i] = value(rows, i + 1);
                    }
                    writer.write(row);
                }
                return writer.finish();
            }
        } catch (SQLException e) {
            throw new DatasetException("Could not read the file: " + e.getMessage(), e);
        }
    }

    /** Reads one page. The sort column must be one of {@code columns}. */
    public Page page(List<Path> files, List<Column> columns, Query query) {
        String from = " FROM " + source(files, Format.PARQUET);
        Condition where = condition(columns, query.search(), query.filters());
        String order = orderBy(columns, query);
        try (Connection connection = DuckDb.open(workDirectory);
                PreparedStatement count = connection.prepareStatement("SELECT count(*)" + from + where.sql());
                PreparedStatement select = connection.prepareStatement(
                        "SELECT *" + from + where.sql() + order + " LIMIT ? OFFSET ?")) {
            bind(count, where);
            int parameters = bind(select, where);
            select.setInt(parameters + 1, query.limit());
            select.setLong(parameters + 2, query.offset());
            return new Page(rows(select, columns.size()), total(count));
        } catch (SQLException e) {
            throw new DatasetException("Could not read the result: " + e.getMessage(), e);
        }
    }

    /** Passes on every row that matches, in order, whatever the limit and offset are. */
    public void forEachMatch(List<Path> files, List<Column> columns, Query query, Consumer<List<Object>> consumer) {
        Condition where = condition(columns, query.search(), query.filters());
        try (Connection connection = DuckDb.open(workDirectory, true);
                PreparedStatement select = connection.prepareStatement(
                        "SELECT * FROM " + source(files, Format.PARQUET) + where.sql() + orderBy(columns, query))) {
            bind(select, where);
            try (ResultSet result = select.executeQuery()) {
                while (result.next()) {
                    consumer.accept(row(result, columns.size()));
                }
            }
        } catch (SQLException e) {
            throw new DatasetException("Could not read the result: " + e.getMessage(), e);
        }
    }

    /**
     * Compares two results that have the same columns. Each row has the keys, and then for each measure the value before, the value
     * after and the change. The largest changes of the first measure come first.
     */
    public Page compare(List<Path> before, List<Path> after, List<Column> columns, Comparison comparison) {
        if (comparison.measures().isEmpty()) {
            throw new IllegalArgumentException("Choose something to compare");
        }
        List<String> grouped = new ArrayList<>();
        List<String> joined = new ArrayList<>(List.of("true"));
        List<String> selected = new ArrayList<>();
        for (int i = 0; i < comparison.keys().size(); i++) {
            grouped.add(column(columns, comparison.keys().get(i)).quotedName() + " AS k" + i);
            joined.add("a.k" + i + " IS NOT DISTINCT FROM b.k" + i);
            selected.add("COALESCE(a.k" + i + ", b.k" + i + ")");
        }
        List<String> changes = new ArrayList<>();
        for (int i = 0; i < comparison.measures().size(); i++) {
            Column measure = column(columns, comparison.measures().get(i));
            grouped.add(expression(new Summary.Measure(Summary.Function.SUM, measure.name()), measure) + " AS m" + i);
            String change = "COALESCE(b.m%1$d, 0) - COALESCE(a.m%1$d, 0)".formatted(i);
            selected.addAll(List.of("a.m" + i, "b.m" + i, change));
            // Adding fractions in another order can change the last digits.
            changes.add("abs(%2$s) > 1e-9 * greatest(abs(COALESCE(a.m%1$d, 0)), abs(COALESCE(b.m%1$d, 0)))".formatted(i, change));
        }
        String group = comparison.keys().isEmpty() ? "" : " GROUP BY " + IntStream.rangeClosed(1, comparison.keys().size()).mapToObj(String::valueOf).collect(Collectors.joining(", "));
        String side = "(SELECT " + String.join(", ", grouped) + " FROM %s" + group + ")";
        String sql = "SELECT " + String.join(", ", selected) + ", count(*) OVER () FROM " + side.formatted(source(before, Format.PARQUET)) + " AS a FULL JOIN "
                + side.formatted(source(after, Format.PARQUET)) + " AS b ON " + String.join(" AND ", joined)
                + (comparison.unchanged() ? "" : " WHERE " + String.join(" OR ", changes)) + " ORDER BY abs(COALESCE(b.m0, 0) - COALESCE(a.m0, 0)) DESC, "
                + IntStream.rangeClosed(1, selected.size()).mapToObj(String::valueOf).collect(Collectors.joining(", ")) + " LIMIT ?";
        try (Connection connection = DuckDb.open(workDirectory); PreparedStatement select = connection.prepareStatement(sql)) {
            select.setInt(1, comparison.limit());
            List<List<Object>> rows = rows(select, selected.size() + 1);
            long total = rows.isEmpty() ? 0 : ((Number) rows.getFirst().getLast()).longValue();
            return new Page(rows.stream().map(r -> r.subList(0, selected.size())).toList(), total);
        } catch (SQLException e) {
            throw new DatasetException("Could not compare the results: " + e.getMessage(), e);
        }
    }

    private static Condition condition(List<Column> columns, String search, List<Filter> filters) {
        List<String> parts = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (Filter filter : filters) {
            Column column = column(columns, filter.column());
            List<String> wanted = filter.values().stream().filter(Objects::nonNull).toList();
            List<String> choices = new ArrayList<>();
            if (!wanted.isEmpty()) {
                choices.add(column.quotedName() + wanted.stream().map(v -> converted(column)).collect(Collectors.joining(", ", " IN (", ")")));
                values.addAll(wanted);
            }
            if (wanted.size() < filter.values().size()) {
                choices.add(column.quotedName() + " IS NULL");
            }
            parts.add(choices.isEmpty() ? "false" : "(" + String.join(" OR ", choices) + ")");
        }
        if (search != null && !search.isBlank()) {
            parts.add(columns.stream().map(c -> "contains(lower(CAST(" + c.quotedName() + " AS VARCHAR)), ?)").collect(Collectors.joining(" OR ", "(", ")")));
            values.addAll(Collections.nCopies(columns.size(), search.toLowerCase(Locale.ROOT)));
        }
        return new Condition(parts.isEmpty() ? "" : " WHERE " + String.join(" AND ", parts), values);
    }

    /** Text that does not suit the column matches nothing. */
    private static String converted(Column column) {
        return switch (column.type()) {
            case STRING -> "?";
            case LONG -> "TRY_CAST(? AS BIGINT)";
            case DOUBLE -> "TRY_CAST(? AS DOUBLE)";
            case DECIMAL -> "TRY_CAST(? AS DECIMAL(38, " + column.scale() + "))";
            case BOOLEAN -> "TRY_CAST(? AS BOOLEAN)";
            case DATE -> "TRY_CAST(? AS DATE)";
            case TIMESTAMP -> "TRY_CAST(? AS TIMESTAMP)";
        };
    }

    /** Returns how many values were set. */
    private static int bind(PreparedStatement statement, Condition condition) throws SQLException {
        for (int i = 0; i < condition.values().size(); i++) {
            statement.setString(i + 1, condition.values().get(i));
        }
        return condition.values().size();
    }

    /** Groups and calculates over every row. The total is one more than the limit if there were more groups. */
    public Page summarise(List<Path> files, List<Column> columns, Summary summary) {
        List<String> selected = new ArrayList<>();
        summary.groupBy().forEach(name -> selected.add(column(columns, name).quotedName()));
        summary.measures().forEach(m -> selected.add(expression(m, column(columns, m.column()))));
        if (summary.measures().isEmpty()) {
            throw new IllegalArgumentException("Choose something to calculate");
        }
        String positions = IntStream.rangeClosed(1, summary.groupBy().size()).mapToObj(String::valueOf).collect(Collectors.joining(", "));
        String grouping = positions.isEmpty() ? "" : " GROUP BY " + positions + " ORDER BY " + positions;
        Condition where = condition(columns, null, summary.filters());
        try (Connection connection = DuckDb.open(workDirectory);
                PreparedStatement select = connection.prepareStatement("SELECT " + String.join(", ", selected) + " FROM "
                        + source(files, Format.PARQUET) + where.sql() + grouping + " LIMIT ?")) {
            select.setInt(bind(select, where) + 1, summary.limit() + 1);
            List<List<Object>> rows = rows(select, selected.size());
            return new Page(rows.subList(0, Math.min(rows.size(), summary.limit())), rows.size());
        } catch (SQLException e) {
            throw new DatasetException("Could not summarise the result: " + e.getMessage(), e);
        }
    }

    private static String expression(Summary.Measure measure, Column column) {
        String name = column.quotedName();
        boolean numeric = List.of(ColumnType.LONG, ColumnType.DECIMAL, ColumnType.DOUBLE).contains(column.type());
        if (!numeric && List.of(Summary.Function.SUM, Summary.Function.AVERAGE).contains(measure.function())) {
            throw new IllegalArgumentException("Column '" + column.name() + "' does not hold numbers");
        }
        return switch (measure.function()) {
            // Adding whole numbers gives a type too wide for the driver, so it is sent as a decimal.
            case SUM -> column.type() == ColumnType.LONG ? "CAST(sum(" + name + ") AS DECIMAL(38, 0))" : "sum(" + name + ")";
            case AVERAGE -> "avg(" + name + ")";
            case MIN -> "min(" + name + ")";
            case MAX -> "max(" + name + ")";
            case COUNT -> "count(" + name + ")";
            case DISTINCT -> "count(DISTINCT " + name + ")";
        };
    }

    private static Column column(List<Column> columns, String name) {
        return columns.stream().filter(c -> c.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown column: " + name));
    }

    /** Rows with the same value keep their stored order. Without that, pages could repeat some rows and never show others. */
    private static String orderBy(List<Column> columns, Query query) {
        if (query.sortBy() == null) {
            return "";
        }
        return " ORDER BY " + column(columns, query.sortBy()).quotedName() + (query.descending() ? " DESC" : " ASC") + " NULLS LAST, " + storedOrder(columns);
    }

    /** DuckDB knows where each row came from, unless the result has columns of the same names. Then every column decides. */
    private static String storedOrder(List<Column> columns) {
        boolean hidden = columns.stream().anyMatch(c -> "file_index".equalsIgnoreCase(c.name()) || "file_row_number".equalsIgnoreCase(c.name()));
        return hidden ? IntStream.rangeClosed(1, columns.size()).mapToObj(String::valueOf).collect(Collectors.joining(", ")) : "file_index, file_row_number";
    }

    private static long total(PreparedStatement count) throws SQLException {
        try (ResultSet result = count.executeQuery()) {
            result.next();
            return result.getLong(1);
        }
    }

    private static List<List<Object>> rows(PreparedStatement select, int width) throws SQLException {
        List<List<Object>> page = new ArrayList<>();
        try (ResultSet result = select.executeQuery()) {
            while (result.next()) {
                page.add(row(result, width));
            }
        }
        return page;
    }

    private static List<Object> row(ResultSet result, int width) throws SQLException {
        List<Object> row = new ArrayList<>(width);
        for (int i = 1; i <= width; i++) {
            row.add(value(result, i));
        }
        return row;
    }

    private static String source(List<Path> files, Format format) {
        String list = files.stream().map(f -> DuckDb.literal(f.toString())).collect(Collectors.joining(",", "[", "]"));
        return switch (format) {
            case PARQUET -> "read_parquet(" + list + ")";
            case CSV -> "read_csv(" + list + ", header=true)";
            case JSON -> "read_json(" + list + ")";
        };
    }

    private static List<Column> columns(ResultSetMetaData meta) throws SQLException {
        List<Column> columns = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            columns.add(new Column(meta.getColumnLabel(i), type(meta.getColumnType(i)), meta.getScale(i)));
        }
        return columns;
    }

    private static ColumnType type(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> ColumnType.LONG;
            case Types.FLOAT, Types.REAL, Types.DOUBLE -> ColumnType.DOUBLE;
            case Types.DECIMAL, Types.NUMERIC -> ColumnType.DECIMAL;
            case Types.BOOLEAN, Types.BIT -> ColumnType.BOOLEAN;
            case Types.DATE -> ColumnType.DATE;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> ColumnType.TIMESTAMP;
            default -> ColumnType.STRING;
        };
    }

    private static Object value(ResultSet rows, int index) throws SQLException {
        Object value = rows.getObject(index);
        return switch (value) {
            case null -> null;
            case Date date -> date.toLocalDate();
            case Timestamp timestamp -> timestamp.toLocalDateTime();
            case java.time.OffsetDateTime time ->
                time.withOffsetSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime();
            case Number number -> number;
            case Boolean bool -> bool;
            case java.time.LocalDate date -> date;
            case java.time.LocalDateTime time -> time;
            default -> value.toString();
        };
    }
}
