// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

/** Writes a result as a file, one row at a time. */
final class ResultFile {

    /** Kinds of file, with the most rows each can hold. */
    enum Format {
        XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 1_048_575), CSV("text/csv;charset=UTF-8", 5_000_000);

        final String mediaType;
        final long maxRows;

        Format(String mediaType, long maxRows) {
            this.mediaType = mediaType;
            this.maxRows = maxRows;
        }
    }

    /** Passes on each row of a result. */
    @FunctionalInterface
    interface Rows {
        void forEach(Consumer<List<Object>> row);
    }

    private static final int MAX_CELL = 32_767;
    private static final int ROWS_IN_MEMORY = 1_000;
    /** A spreadsheet would take text that starts with one of these for a formula. */
    private static final String FORMULA = "=+-@\t\r";

    private ResultFile() {
    }

    /** @param about where the result came from, for a second sheet. CSV has no place for it */
    static void write(Format format, List<Column> columns, Rows rows, Map<String, String> about, OutputStream out) throws IOException {
        try {
            if (format == Format.XLSX) {
                excel(columns, rows, about, out);
            } else {
                csv(columns, rows, out);
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void excel(List<Column> columns, Rows rows, Map<String, String> about, OutputStream out) throws IOException {
        try (Workbook book = new Workbook(out, "Explorer Desktop", "1.0")) {
            Worksheet sheet = book.newWorksheet("Result");
            for (int i = 0; i < columns.size(); i++) {
                sheet.value(0, i, columns.get(i).name());
                sheet.style(0, i).bold().set();
            }
            sheet.freezePane(0, 1);
            int[] at = {0};
            rows.forEach(row -> {
                at[0]++;
                for (int i = 0; i < row.size(); i++) {
                    cell(sheet, at[0], i, row.get(i));
                }
                if (at[0] % ROWS_IN_MEMORY == 0) {
                    flush(sheet);
                }
            });
            sheet.finish();
            Worksheet source = book.newWorksheet("About");
            int line = 0;
            for (Map.Entry<String, String> entry : about.entrySet()) {
                source.value(line, 0, entry.getKey());
                source.value(line++, 1, shortened(entry.getValue()));
            }
        }
    }

    private static void flush(Worksheet sheet) {
        try {
            sheet.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void cell(Worksheet sheet, int row, int column, Object value) {
        switch (value) {
            case null -> { }
            case Number number -> sheet.value(row, column, number);
            case Boolean bool -> sheet.value(row, column, bool);
            case LocalDate date -> {
                sheet.value(row, column, date);
                sheet.style(row, column).format("yyyy-mm-dd").set();
            }
            case LocalDateTime time -> {
                sheet.value(row, column, time);
                sheet.style(row, column).format("yyyy-mm-dd hh:mm:ss").set();
            }
            default -> sheet.value(row, column, shortened(value.toString()));
        }
    }

    private static String shortened(String text) {
        return text.substring(0, Math.min(text.length(), MAX_CELL));
    }

    private static void csv(List<Column> columns, Rows rows, OutputStream out) throws IOException {
        Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        // Without this mark, Excel misreads letters such as é.
        writer.write('\ufeff');
        line(writer, columns.stream().map(c -> text(c.name(), ColumnType.STRING)).toList());
        rows.forEach(row -> {
            List<String> cells = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                cells.add(text(row.get(i), columns.get(i).type()));
            }
            line(writer, cells);
        });
        writer.flush();
    }

    private static void line(Writer writer, List<String> cells) {
        try {
            writer.write(String.join(",", cells));
            writer.write("\r\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String text(Object value, ColumnType type) {
        String text = switch (value) {
            case null -> "";
            case BigDecimal decimal -> decimal.toPlainString();
            default -> value.toString();
        };
        if (type != ColumnType.STRING || text.isEmpty()) {
            return text;
        }
        String safe = FORMULA.indexOf(text.charAt(0)) >= 0 ? "'" + text : text;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }
}
