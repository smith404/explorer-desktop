// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.engine.model.PdfLayout.Chart;
import com.explorerdesktop.engine.model.PdfLayout.ChartKind;
import com.explorerdesktop.engine.query.PlainValues;
import com.explorerdesktop.engine.query.QueryTable;
import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.DoubleStream;

/** Draws bars or lines. Rows with the same value along the axis are added up. */
final class PdfChart {

    /** The colours of the charts on the pages of a tool, in the same order. */
    private static final List<Color> COLORS = List.of(new Color(0x257de0), new Color(0xf47230), new Color(0x00b894), new Color(0xf2a600),
            new Color(0xee7fac), new Color(0x008a17), new Color(0x6a4ce2), new Color(0xec4647));
    private static final float SIZE = 8;
    private static final float HEIGHT = 190;
    private static final float ROW = 17;
    private static final float GAP = 6;
    private static final float THICKEST = 22;
    private static final int MOST_BARS = 40;
    private static final int MOST_POINTS = 2_000;
    /** Points are only marked while they can be told apart. */
    private static final int MARKED_POINTS = 40;
    private static final int STEPS = 5;
    private final PdfPages pages;
    private final Chart chart;
    private final List<String> names = new ArrayList<>();
    /** The values of each name, one for each colour. A missing value is not a number. */
    private final List<double[]> values = new ArrayList<>();
    private final int leftOut;
    private final PdfScale scale;

    PdfChart(PdfPages pages, QueryTable table, Chart chart) {
        this.pages = pages;
        this.chart = chart;
        Map<String, double[]> groups = groups(table, chart);
        int most = chart.kind() == ChartKind.BAR ? MOST_BARS : MOST_POINTS;
        groups.entrySet().stream().limit(most).forEach(group -> {
            names.add(pages.typeface(false).known(group.getKey()));
            values.add(group.getValue());
        });
        leftOut = Math.max(0, groups.size() - most);
        scale = PdfScale.of(values.stream().flatMapToDouble(DoubleStream::of).filter(Double::isFinite), chart.kind() == ChartKind.BAR, STEPS);
    }

    private static Map<String, double[]> groups(QueryTable table, Chart chart) {
        table.column(chart.x());
        for (String column : chart.y()) {
            if (!table.column(column).column().isNumber()) {
                throw new IllegalArgumentException("column '" + column + "' has no numbers to draw");
            }
        }
        Map<String, double[]> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : table.rows()) {
            Object name = row.get(chart.x());
            double[] sums = groups.computeIfAbsent(name == null ? "(blank)" : PlainValues.text(name),
                    n -> DoubleStream.generate(() -> Double.NaN).limit(chart.y().size()).toArray());
            for (int i = 0; i < sums.length; i++) {
                if (row.get(chart.y().get(i)) instanceof Number number) {
                    sums[i] = Double.isNaN(sums[i]) ? number.doubleValue() : sums[i] + number.doubleValue();
                }
            }
        }
        return groups;
    }

    private boolean sideways() {
        return chart.horizontal() && chart.kind() == ChartKind.BAR;
    }

    /** What the drawing needs, without the notes under it. */
    float height() {
        if (names.isEmpty()) {
            return 2 * SIZE;
        }
        float legend = chart.y().size() > 1 ? 2 * SIZE + GAP : 0;
        float drawing = sideways() ? names.size() * Math.max(ROW, chart.y().size() * SIZE) + 2 * SIZE : HEIGHT;
        return legend + Math.min(drawing, pages.fullHeight() * 0.8f);
    }

    void draw() throws IOException {
        if (names.isEmpty()) {
            pages.text("There is nothing to chart.", PdfPages.LEFT, pages.y() - SIZE, SIZE, false, PdfPages.SOFT);
            pages.down(2 * SIZE);
            return;
        }
        float bottom = pages.y() - height();
        if (chart.y().size() > 1) {
            legend();
        }
        if (sideways()) {
            sidewaysBars(bottom);
        } else {
            upright(bottom);
        }
        pages.down(pages.y() - bottom);
        if (leftOut > 0) {
            pages.text("The first %,d of %,d are shown.".formatted(names.size(), names.size() + leftOut), PdfPages.LEFT, pages.y() - 2 * SIZE, SIZE, false, PdfPages.SOFT);
            pages.down(2 * SIZE + GAP);
        }
    }

    private void legend() throws IOException {
        float x = PdfPages.LEFT;
        float room = pages.width() / chart.y().size();
        for (int i = 0; i < chart.y().size(); i++) {
            String name = pages.typeface(false).cut(chart.y().get(i), SIZE, room - 3 * SIZE);
            pages.box(x, pages.y() - SIZE, SIZE, SIZE, COLORS.get(i));
            pages.text(name, x + SIZE + 4, pages.y() - SIZE + 1, SIZE, false, PdfPages.INK);
            x += pages.typeface(false).width(name, SIZE) + 3 * SIZE;
        }
        pages.down(2 * SIZE + GAP);
    }

    private void sidewaysBars(float bottom) throws IOException {
        PdfTypeface face = pages.typeface(false);
        float label = Math.min(pages.width() * 0.35f, (float) names.stream().mapToDouble(n -> face.width(n, SIZE)).max().orElse(0)) + GAP;
        float left = PdfPages.LEFT + label;
        // Leaves room for the figure at the end of the longest bar.
        float width = pages.width() - label - 5 * SIZE;
        float base = bottom + 2 * SIZE;
        for (double tick : scale.ticks()) {
            float x = left + scale.part(tick) * width;
            pages.line(x, base, x, pages.y(), 0.5f, PdfPages.RULE);
            String text = scale.text(tick);
            pages.text(text, x - face.width(text, SIZE) / 2, bottom + GAP / 2, SIZE, false, PdfPages.SOFT);
        }
        float pitch = (pages.y() - base) / names.size();
        float thick = Math.min(THICKEST, pitch * 0.7f) / chart.y().size();
        for (int i = 0; i < names.size(); i++) {
            float middle = pages.y() - (i + 0.5f) * pitch;
            pages.textBefore(face.cut(names.get(i), SIZE, label - GAP), left - GAP, middle - SIZE * 0.35f, SIZE, false, PdfPages.INK);
            for (int s = 0; s < chart.y().size(); s++) {
                double value = values.get(i)[s];
                if (!Double.isNaN(value)) {
                    float zero = left + scale.part(0) * width;
                    float end = left + scale.part(value) * width;
                    pages.box(Math.min(zero, end), middle + thick * (chart.y().size() / 2f - s - 1), Math.abs(end - zero), Math.max(1, thick - 0.8f), COLORS.get(s));
                    if (chart.y().size() == 1) {
                        pages.text(PdfScale.compact(value), Math.max(zero, end) + 3, middle - SIZE * 0.35f, SIZE, false, PdfPages.INK);
                    }
                }
            }
        }
    }

    private void upright(float bottom) throws IOException {
        PdfTypeface face = pages.typeface(false);
        float label = (float) scale.ticks().stream().mapToDouble(t -> face.width(scale.text(t), SIZE)).max().orElse(0) + GAP;
        float left = PdfPages.LEFT + label;
        float width = pages.width() - label;
        float base = bottom + 2 * SIZE;
        float height = pages.y() - base - SIZE / 2;
        for (double tick : scale.ticks()) {
            float level = base + scale.part(tick) * height;
            pages.line(left, level, left + width, level, 0.5f, PdfPages.RULE);
            pages.textBefore(scale.text(tick), left - GAP, level - SIZE * 0.35f, SIZE, false, PdfPages.SOFT);
        }
        float pitch = width / names.size();
        names(left, bottom, pitch);
        for (int s = 0; s < chart.y().size(); s++) {
            if (chart.kind() == ChartKind.LINE) {
                line(s, left, base, pitch, height);
            } else {
                bars(s, left, base, pitch, height);
            }
        }
    }

    /** As many names as fit along the axis. */
    private void names(float left, float bottom, float pitch) throws IOException {
        PdfTypeface face = pages.typeface(false);
        float widest = Math.min(90, (float) names.stream().mapToDouble(n -> face.width(n, SIZE)).max().orElse(0));
        int every = Math.max(1, (int) Math.ceil((widest + GAP) / pitch));
        for (int i = 0; i < names.size(); i += every) {
            String name = face.cut(names.get(i), SIZE, Math.max(widest, pitch - GAP));
            float x = left + (i + 0.5f) * pitch - face.width(name, SIZE) / 2;
            float last = PdfPages.LEFT + pages.width() - face.width(name, SIZE);
            pages.text(name, Math.clamp(x, PdfPages.LEFT, Math.max(PdfPages.LEFT, last)), bottom + GAP / 2, SIZE, false, PdfPages.SOFT);
        }
    }

    private void bars(int series, float left, float base, float pitch, float height) throws IOException {
        int count = chart.y().size();
        float thick = Math.min(THICKEST * 2, pitch * 0.7f) / count;
        for (int i = 0; i < names.size(); i++) {
            double value = values.get(i)[series];
            if (!Double.isNaN(value)) {
                float zero = base + scale.part(0) * height;
                float end = base + scale.part(value) * height;
                pages.box(left + (i + 0.5f) * pitch + thick * (series - count / 2f), Math.min(zero, end), Math.max(0.5f, thick - 0.8f), Math.abs(end - zero), COLORS.get(series));
            }
        }
    }

    /** A missing value leaves a gap. */
    private void line(int series, float left, float base, float pitch, float height) throws IOException {
        List<float[]> points = new ArrayList<>();
        for (int i = 0; i <= names.size(); i++) {
            double value = i < names.size() ? values.get(i)[series] : Double.NaN;
            if (!Double.isNaN(value)) {
                points.add(new float[] {left + (i + 0.5f) * pitch, base + scale.part(value) * height});
            } else if (!points.isEmpty()) {
                if (points.size() > 1) {
                    pages.path(points, 1.5f, COLORS.get(series));
                }
                if (names.size() <= MARKED_POINTS || points.size() == 1) {
                    for (float[] point : points) {
                        pages.box(point[0] - 2, point[1] - 2, 4, 4, COLORS.get(series));
                    }
                }
                points.clear();
            }
        }
    }
}
