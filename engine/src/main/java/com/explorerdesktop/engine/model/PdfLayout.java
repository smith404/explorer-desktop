// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.util.List;

/**
 * What a PDF document looks like. Texts can hold the same tags as a Word or Excel template.
 *
 * @param header small text at the top of every page
 * @param footer small text at the bottom of every page, beside the page number
 * @param blocks the parts of the document, from top to bottom
 */
public record PdfLayout(Paper paper, boolean landscape, String header, String footer, List<Block> blocks) {

    /** Sizes of paper. */
    public enum Paper { A4, LETTER }

    /** Kinds of block. */
    public enum BlockType {
        HEADING("heading"), SUBHEADING("smaller heading"), TEXT("text"), FIGURES("key figures"), TABLE("table"), CHART("chart"), PAGE_BREAK("page break");

        /** What people call it. */
        public final String label;

        BlockType(String label) {
            this.label = label;
        }

        public boolean showsResult() {
            return this == TABLE || this == CHART;
        }
    }

    /** Ways to draw a chart. */
    public enum ChartKind { BAR, LINE }

    /**
     * One part of a document.
     *
     * @param text the text itself, or the title of a table or chart
     * @param step the step whose rows a table or chart shows
     * @param columns what a table shows, or none for every column
     * @param figures what a row of key figures shows
     */
    public record Block(BlockType type, String text, String step, List<Column> columns, List<Figure> figures, Chart chart) {

        public Block {
            columns = columns == null ? List.of() : List.copyOf(columns);
            figures = figures == null ? List.of() : List.copyOf(figures);
        }
    }

    /**
     * A column of a table.
     *
     * @param label its heading, or null for its own name
     * @param format such as {@code #,##0.00} or {@code d MMM yyyy}, or null
     * @param total true to add it up in a last row
     */
    public record Column(String name, String label, String format, boolean total) {
    }

    /** A number that stands out, such as a total. */
    public record Figure(String label, String text) {
    }

    /**
     * A chart of a step's rows.
     *
     * @param x the column along the axis
     * @param y the columns with the values, each of which gets a colour
     * @param horizontal true for bars that run from left to right
     */
    public record Chart(ChartKind kind, String x, List<String> y, boolean horizontal) {

        public Chart {
            kind = kind == null ? ChartKind.BAR : kind;
            y = y == null ? List.of() : List.copyOf(y);
        }
    }

    public PdfLayout {
        paper = paper == null ? Paper.A4 : paper;
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }
}
