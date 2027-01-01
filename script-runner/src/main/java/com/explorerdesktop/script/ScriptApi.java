// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.script;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.dataset.PartWriter;
import groovy.lang.Closure;
import groovy.lang.GString;
import groovy.lang.Script;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Base class of every script. Scripts read earlier results with {@code eachRow('step') { row -> ... }} and
 * write rows with {@code emit(name: value)}.
 */
public abstract class ScriptApi extends Script {

    private static final int DECIMAL_SCALE = 10;
    private static final int SAMPLE_ROWS = 1_000;
    /** From narrow to wide. */
    private static final List<ColumnType> NUMERIC = List.of(ColumnType.LONG, ColumnType.DECIMAL, ColumnType.DOUBLE);
    private Path work;
    private Path output;
    private PartWriter writer;
    private List<Column> columns;
    private final List<Map<String, Object>> sample = new ArrayList<>();
    /** The type that each column needs so far, in order. Null for a column that has had no value yet. */
    private final Map<String, ColumnType> types = new LinkedHashMap<>();
    /** The columns that each finished file was written with. */
    private final Map<String, List<Column>> written = new HashMap<>();

    void prepare(Path workDirectory, Path outputDirectory) {
        this.work = workDirectory;
        this.output = outputDirectory;
    }

    /** Calls the closure once for each row of an earlier step's result. */
    public void eachRow(String step, Closure<?> action) {
        new DatasetReader(work).forEachRow(files(step), action::call);
    }

    /** Loads a small result into memory. Use {@link #eachRow} for large ones. */
    public List<Map<String, Object>> rows(String step) {
        List<Map<String, Object>> all = new ArrayList<>();
        new DatasetReader(work).forEachRow(files(step), all::add);
        return all;
    }

    /** Adds a row to this step's result. */
    public void emit(Map<String, Object> row) {
        if (writer == null) {
            sample.add(new LinkedHashMap<>(row));
            if (sample.size() >= SAMPLE_ROWS) {
                openWriter();
            }
        } else {
            widenFor(row);
            write(row);
        }
    }

    Manifest finish() {
        if (writer == null) {
            if (sample.isEmpty()) {
                throw new IllegalStateException("The script did not emit any rows");
            }
            openWriter();
        }
        try (PartWriter closing = writer) {
            Manifest manifest = closing.finish();
            return new Manifest(columns, manifest.parts().stream().map(part -> converted(closing, part)).toList());
        }
    }

    private List<Path> files(String step) {
        if (!step.matches("[A-Za-z]\\w*") || !Files.isDirectory(work.resolve("data").resolve(step))) {
            throw new IllegalArgumentException("No result from step '" + step + "'. Add it to this step's inputs.");
        }
        try (Stream<Path> parts = Files.list(work.resolve("data").resolve(step))) {
            return parts.sorted().toList();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Column types start with what the first rows need. */
    private void openWriter() {
        sample.forEach(row -> row.forEach((name, value) -> types.put(name, widen(types.get(name), typeOf(value)))));
        columns = columns();
        writer = new PartWriter(work, columns, PartWriter.DEFAULT_ROWS_PER_PART, (name, file) -> {
            Files.copy(file, output.resolve(name));
            written.put(name, columns);
        });
        sample.forEach(this::write);
        sample.clear();
    }

    private List<Column> columns() {
        return types.entrySet().stream().map(e -> new Column(e.getKey(), e.getValue() == null ? ColumnType.STRING : e.getValue(), DECIMAL_SCALE)).toList();
    }

    private static ColumnType typeOf(Object value) {
        return switch (value) {
            case null -> null;
            case Boolean ignored -> ColumnType.BOOLEAN;
            case BigDecimal ignored -> ColumnType.DECIMAL;
            case BigInteger ignored -> ColumnType.DECIMAL;
            case Float ignored -> ColumnType.DOUBLE;
            case Double ignored -> ColumnType.DOUBLE;
            case Number ignored -> ColumnType.LONG;
            case LocalDate ignored -> ColumnType.DATE;
            case LocalDateTime ignored -> ColumnType.TIMESTAMP;
            default -> ColumnType.STRING;
        };
    }

    /** The type that holds both. Null stands for a column that has had no value yet. */
    private static ColumnType widen(ColumnType a, ColumnType b) {
        if (a == b || b == null) {
            return a;
        }
        if (a == null) {
            return b;
        }
        return NUMERIC.contains(a) && NUMERIC.contains(b) ? NUMERIC.get(Math.max(NUMERIC.indexOf(a), NUMERIC.indexOf(b))) : ColumnType.STRING;
    }

    /** A later row can show that a column needs a wider type, such as decimals after many whole numbers. */
    private void widenFor(Map<String, Object> row) {
        row.forEach((name, value) -> {
            if (!types.containsKey(name)) {
                throw new IllegalArgumentException(
                        "Column '%s' first appears after row %d. Emit every column from the start.".formatted(name, SAMPLE_ROWS));
            }
            ColumnType type = types.get(name);
            ColumnType wider = widen(type, typeOf(value));
            if (type == null || NUMERIC.contains(wider)) {
                types.put(name, wider);
            }
        });
        List<Column> needed = columns();
        if (!needed.equals(columns)) {
            writer.changeColumns(needed);
            columns = needed;
        }
    }

    private void write(Map<String, Object> row) {
        writer.write(columns.stream().map(c -> row.get(c.name()) instanceof GString text ? text.toString() : row.get(c.name()))
                .toArray());
    }

    /** Files that were written before a column became wider get the same types as the rest. */
    private Part converted(PartWriter open, Part part) {
        return columns.equals(written.get(part.name())) ? part : new Part(part.name(), part.rows(), open.convert(output.resolve(part.name()), columns));
    }
}
