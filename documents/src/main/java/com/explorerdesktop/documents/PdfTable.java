// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.engine.model.PdfLayout.Column;
import com.explorerdesktop.engine.query.PlainValues;
import com.explorerdesktop.engine.query.QueryTable;
import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Draws rows. The headings are repeated on every page. */
final class PdfTable {

    private static final float SIZE = 8.5f;
    private static final float LEADING = 11.5f;
    private static final float GAP = 5;
    /** Room for a few letters. With less, a table cannot be read. */
    private static final float NARROWEST = 30;
    private static final int MOST_LINES = 25;
    /** Rows that decide how wide the columns are. */
    private static final int SAMPLE = 1_000;
    private final PdfPages pages;
    private final QueryTable table;
    private final List<Column> columns;
    private final List<Boolean> numbers;
    private float[] widths;

    PdfTable(PdfPages pages, QueryTable table, List<Column> chosen) {
        this.pages = pages;
        this.table = table;
        this.columns = chosen.isEmpty() ? table.columns().stream().map(c -> new Column(c.name(), null, null, false)).toList() : chosen;
        this.numbers = columns.stream().map(c -> table.column(c.name()).column().isNumber()).toList();
    }

    void draw() throws IOException {
        if (columns.size() * NARROWEST > pages.width()) {
            throw new IllegalArgumentException("%d columns do not fit on the page. Choose at most %d, or turn the page on its side"
                    .formatted(columns.size(), (int) (pages.width() / NARROWEST)));
        }
        List<String> headings = columns.stream().map(c -> c.label() == null || c.label().isBlank() ? c.name() : c.label()).toList();
        List<String> totals = columns.stream().anyMatch(Column::total) ? totals() : null;
        widths = widths(headings, totals);
        List<List<String>> top = wrap(headings, true);
        pages.need(height(top) + 2 * (LEADING + GAP));
        heading(top);
        for (Map<String, Object> row : table.rows()) {
            row(wrap(columns.stream().map(c -> text(c, row.get(c.name()))).toList(), false), top, false);
        }
        if (table.rows().isEmpty()) {
            pages.text("There are no rows.", PdfPages.LEFT + GAP, pages.y() - LEADING, SIZE, false, PdfPages.SOFT);
            pages.down(LEADING + GAP);
        } else if (totals != null) {
            row(wrap(totals, true), top, true);
        }
    }

    private static String text(Column column, Object value) {
        try {
            return column.format() == null || column.format().isBlank() ? PlainValues.text(value) : PlainValues.formatted(value, column.format());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("column '" + column.name() + "': " + e.getMessage(), e);
        }
    }

    private List<String> totals() {
        List<String> totals = new ArrayList<>();
        for (Column column : columns) {
            totals.add(column.total() ? text(column, PlainValues.sum(table.column(column.name()))) : "");
        }
        if (totals.getFirst().isEmpty()) {
            totals.set(0, "Total");
        }
        return totals;
    }

    /** Gives narrow columns what they need and shares the rest among the wide ones. */
    private float[] widths(List<String> headings, List<String> totals) {
        float[] wanted = new float[columns.size()];
        for (int i = 0; i < wanted.length; i++) {
            Column column = columns.get(i);
            float widest = Math.max(wide(headings.get(i), true), totals == null ? 0 : wide(totals.get(i), true));
            for (Map<String, Object> row : table.rows().subList(0, Math.min(SAMPLE, table.rows().size()))) {
                widest = Math.max(widest, wide(text(column, row.get(column.name())), false));
            }
            wanted[i] = Math.max(NARROWEST, widest + 2 * GAP + 1);
        }
        float left = pages.width();
        List<Integer> order = IntStream.range(0, wanted.length).boxed().sorted((a, b) -> Float.compare(wanted[a], wanted[b])).toList();
        for (int i = 0; i < wanted.length; i++) {
            int column = order.get(i);
            wanted[column] = Math.min(wanted[column], left / (wanted.length - i));
            left -= wanted[column];
        }
        float stretch = pages.width() / (pages.width() - left);
        for (int i = 0; i < wanted.length; i++) {
            wanted[i] *= stretch;
        }
        return wanted;
    }

    private float wide(String text, boolean strong) {
        PdfTypeface face = pages.typeface(strong);
        return (float) text.lines().mapToDouble(line -> face.width(face.known(line), SIZE)).max().orElse(0);
    }

    private List<List<String>> wrap(List<String> cells, boolean strong) {
        return IntStream.range(0, cells.size()).mapToObj(i -> pages.typeface(strong).wrap(cells.get(i), SIZE, widths[i] - 2 * GAP, MOST_LINES)).toList();
    }

    private static float height(List<List<String>> cells) {
        return cells.stream().mapToInt(List::size).max().orElse(1) * LEADING + GAP;
    }

    private void heading(List<List<String>> cells) throws IOException {
        pages.box(PdfPages.LEFT, pages.y() - height(cells), pages.width(), height(cells), PdfPages.FILL);
        cells(cells, true);
        rule(1, PdfPages.SOFT);
    }

    private void row(List<List<String>> cells, List<List<String>> top, boolean total) throws IOException {
        if (!pages.hasRoom(height(cells))) {
            pages.newPage();
            heading(top);
        }
        if (total) {
            rule(1, PdfPages.SOFT);
        }
        cells(cells, total);
        if (!total) {
            rule(0.5f, PdfPages.RULE);
        }
    }

    private void rule(float thickness, Color color) throws IOException {
        pages.line(PdfPages.LEFT, pages.y(), PdfPages.LEFT + pages.width(), pages.y(), thickness, color);
    }

    private void cells(List<List<String>> cells, boolean strong) throws IOException {
        float x = PdfPages.LEFT;
        for (int i = 0; i < cells.size(); i++) {
            float baseline = pages.y() - LEADING + 1;
            for (String line : cells.get(i)) {
                if (Boolean.TRUE.equals(numbers.get(i))) {
                    pages.textBefore(line, x + widths[i] - GAP, baseline, SIZE, strong, PdfPages.INK);
                } else {
                    pages.text(line, x + GAP, baseline, SIZE, strong, PdfPages.INK);
                }
                baseline -= LEADING;
            }
            x += widths[i];
        }
        pages.down(height(cells));
    }
}
