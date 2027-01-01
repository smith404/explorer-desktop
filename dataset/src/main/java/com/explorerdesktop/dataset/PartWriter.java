// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;

/**
 * Writes rows as a series of Parquet files of limited size. Each file is handed to the sink and then
 * deleted, so disk and memory use stay flat however many rows are written.
 */
public final class PartWriter implements AutoCloseable {

    public static final int DEFAULT_ROWS_PER_PART = 250_000;
    private static final String FILE_OPTIONS = " (FORMAT parquet, COMPRESSION zstd)";

    /** Receives each finished file. */
    @FunctionalInterface
    public interface Sink {
        void accept(String name, Path file) throws IOException;
    }

    private final Path directory;
    private List<Column> columns;
    private final int rowsPerPart;
    private final Sink sink;
    private final Connection connection;
    private final List<Part> parts = new ArrayList<>();
    private DuckDBAppender appender;
    private long pending;

    public PartWriter(Path directory, List<Column> columns, int rowsPerPart, Sink sink) {
        if (columns.isEmpty()) {
            throw new DatasetException("A result needs at least one column");
        }
        this.directory = directory;
        this.columns = List.copyOf(columns);
        this.rowsPerPart = rowsPerPart;
        this.sink = sink;
        try {
            this.connection = DuckDb.open(directory);
            startPart();
        } catch (SQLException e) {
            throw new DatasetException("Could not start writing the result", e);
        }
    }

    private void startPart() throws SQLException {
        StringBuilder ddl = new StringBuilder("CREATE OR REPLACE TABLE part (");
        for (int i = 0; i < columns.size(); i++) {
            ddl.append(i == 0 ? "" : ", ").append(columns.get(i).quotedName()).append(' ').append(columns.get(i).sqlType());
        }
        execute(ddl.append(')').toString());
        appender = connection.unwrap(DuckDBConnection.class).createAppender(DuckDBConnection.DEFAULT_SCHEMA, "part");
        pending = 0;
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Gives the rows that follow other column types. Files written before keep theirs until {@link #convert} changes them. */
    public void changeColumns(List<Column> changed) {
        try {
            if (pending > 0) {
                finishPart();
            } else {
                appender.close();
            }
            columns = List.copyOf(changed);
            startPart();
        } catch (SQLException | IOException e) {
            throw new DatasetException("Could not change the columns of the result", e);
        }
    }

    /** Rewrites a stored file with other column types, and returns its new size. */
    public long convert(Path file, List<Column> wanted) {
        Path converted = directory.resolve("converted.parquet");
        String selected = wanted.stream().map(c -> "CAST(%1$s AS %2$s) AS %1$s".formatted(c.quotedName(), c.sqlType())).collect(Collectors.joining(", "));
        try {
            execute("COPY (SELECT " + selected + " FROM read_parquet(" + DuckDb.literal(file.toString()) + ")) TO "
                    + DuckDb.literal(converted.toString()) + FILE_OPTIONS);
            Files.move(converted, file, StandardCopyOption.REPLACE_EXISTING);
            return Files.size(file);
        } catch (SQLException | IOException e) {
            throw new DatasetException("Could not convert a part of the result", e);
        }
    }

    /**
     * Adds a row. Values must be in column order; null is allowed.
     *
     * @throws UnstorableValueException if a value does not fit its column
     */
    public void write(Object[] row) {
        try {
            appender.beginRow();
            for (int i = 0; i < columns.size(); i++) {
                append(columns.get(i), row[i]);
            }
            appender.endRow();
        } catch (SQLException e) {
            throw new UnstorableValueException("Could not write a result row: " + e.getMessage(), e);
        }
        pending++;
        if (pending >= rowsPerPart) {
            try {
                finishPart();
                startPart();
            } catch (SQLException | IOException e) {
                throw new DatasetException("Could not write a part of the result: " + e.getMessage(), e);
            }
        }
    }

    private void append(Column column, Object value) throws SQLException {
        if (value == null) {
            appender.appendNull();
            return;
        }
        try {
            switch (column.type()) {
                case STRING -> appender.append(value.toString());
                case LONG -> appender.append(whole(column, (Number) value));
                case DOUBLE -> appender.append(((Number) value).doubleValue());
                case DECIMAL -> appender.append(decimal((Number) value).setScale(column.scale(), RoundingMode.HALF_UP));
                case BOOLEAN -> appender.append(((Boolean) value).booleanValue());
                case DATE -> appender.append((LocalDate) value);
                case TIMESTAMP -> appender.append((LocalDateTime) value);
            }
        } catch (ClassCastException e) {
            throw new UnstorableValueException("Column '%s' holds %s values but got '%s'"
                    .formatted(column.name(), column.type(), value), e);
        }
    }

    /** Refuses a fraction, because cutting it off would silently give a wrong number. */
    private static long whole(Column column, Number value) {
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return value.longValue();
        }
        try {
            return decimal(value).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new UnstorableValueException("Column '%s' holds whole numbers but got %s".formatted(column.name(), value), e);
        }
    }

    private static BigDecimal decimal(Number value) {
        return value instanceof BigDecimal big ? big : new BigDecimal(value.toString());
    }

    private void finishPart() throws SQLException, IOException {
        appender.close();
        String name = "part-%05d.parquet".formatted(parts.size());
        Path file = directory.resolve(name);
        execute("COPY part TO " + DuckDb.literal(file.toString()) + FILE_OPTIONS);
        long bytes = Files.size(file);
        sink.accept(name, file);
        Files.deleteIfExists(file);
        parts.add(new Part(name, pending, bytes));
    }

    /** Writes any remaining rows. An empty result still gets one file, so its columns are readable. */
    public Manifest finish() {
        try {
            if (pending > 0 || parts.isEmpty()) {
                finishPart();
            }
            return new Manifest(columns, parts);
        } catch (SQLException | IOException e) {
            throw new DatasetException("Could not finish writing the result", e);
        }
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException e) {
            throw new DatasetException("Could not release the result writer", e);
        }
    }
}
