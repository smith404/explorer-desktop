// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.engine.model.PdfLayout;
import com.explorerdesktop.engine.model.PdfLayout.Block;
import com.explorerdesktop.engine.model.PdfLayout.BlockType;
import com.explorerdesktop.engine.model.PdfLayout.Figure;
import com.explorerdesktop.engine.query.QueryTable;
import com.explorerdesktop.engine.query.TextTemplate;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.interactive.viewerpreferences.PDViewerPreferences;

/** Makes a PDF from a layout. It holds nothing that can run, and no links. */
final class PdfDocument {

    private static final float HEADING = 20;
    private static final float SUBHEADING = 13;
    private static final float TEXT = 10;
    private static final float LABEL = 8;
    private static final float GAP = 12;
    /** What stays with a heading, so that it is never the last thing on a page. */
    private static final float FOLLOWING = 60;
    private static final int FIGURES_IN_ROW = 4;
    private final PdfPages pages;
    private final Map<String, Object> values;

    private PdfDocument(PdfPages pages, Map<String, Object> values) {
        this.pages = pages;
        this.values = values;
    }

    /** @throws IllegalArgumentException if the values do not suit the layout, with the part it is about */
    static void write(PdfLayout layout, Map<String, Object> values, String title, OutputStream out) throws IOException {
        // Large documents are kept in a temporary file while they are made.
        try (PDDocument document = new PDDocument(IOUtils.createTempFileOnlyStreamCache()); PdfPages pages = new PdfPages(document, layout)) {
            PdfDocument pdf = new PdfDocument(pages, values);
            for (int i = 0; i < layout.blocks().size(); i++) {
                pdf.placed(layout.blocks().get(i), i + 1);
            }
            pages.finish(pdf.filled(layout.header()), pdf.filled(layout.footer()));
            describe(document, title);
            document.save(out);
        }
    }

    private static void describe(PDDocument document, String title) {
        PDDocumentInformation about = new PDDocumentInformation();
        about.setTitle(title);
        about.setCreator("Explorer Desktop");
        document.setDocumentInformation(about);
        document.getDocumentCatalog().setLanguage("en-GB");
        PDViewerPreferences shown = new PDViewerPreferences(document.getDocumentCatalog().getCOSObject());
        shown.setDisplayDocTitle(true);
        document.getDocumentCatalog().setViewerPreferences(shown);
    }

    private void placed(Block block, int number) throws IOException {
        try {
            add(block);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Part %d (%s): %s".formatted(number, block.type().label, e.getMessage()), e);
        }
    }

    private String filled(String text) {
        return text == null ? "" : TextTemplate.parse(text).render(values).strip();
    }

    private void add(Block block) throws IOException {
        String text = filled(block.text());
        switch (block.type()) {
            case HEADING -> heading(text, HEADING);
            case SUBHEADING -> heading(text, SUBHEADING);
            case TEXT -> text(text);
            case FIGURES -> figures(block.figures());
            case TABLE -> {
                title(text, FOLLOWING);
                new PdfTable(pages, table(block.step()), block.columns()).draw();
                pages.down(GAP);
            }
            case CHART -> {
                PdfChart chart = new PdfChart(pages, table(block.step()), block.chart());
                title(text, chart.height());
                pages.need(chart.height());
                chart.draw();
                pages.down(GAP);
            }
            case PAGE_BREAK -> {
                if (!pages.atTop()) {
                    pages.newPage();
                }
            }
        }
    }

    private QueryTable table(String step) {
        if (values.get(step) instanceof QueryTable table) {
            return table;
        }
        throw new IllegalArgumentException("step '" + step + "' has no rows here");
    }

    private void heading(String text, float size) throws IOException {
        if (!text.isEmpty()) {
            pages.need(size * PdfPages.LEADING + FOLLOWING);
            pages.paragraph(text, size, true);
            pages.down(size * 0.4f);
        }
    }

    private void text(String text) throws IOException {
        if (!text.isEmpty()) {
            pages.paragraph(text, TEXT, false);
            pages.down(GAP * 0.7f);
        }
    }

    private void title(String text, float following) throws IOException {
        if (!text.isEmpty()) {
            pages.need(TEXT * PdfPages.LEADING + GAP / 2 + following);
            pages.paragraph(text, TEXT, true);
            pages.down(GAP / 2);
        }
    }

    private void figures(List<Figure> figures) throws IOException {
        int across = Math.min(FIGURES_IN_ROW, figures.size());
        float width = (pages.width() - (across - 1) * GAP) / across;
        float height = LABEL + HEADING + 2 * GAP;
        for (int i = 0; i < figures.size(); i += across) {
            pages.need(height);
            float x = PdfPages.LEFT;
            for (Figure figure : figures.subList(i, Math.min(figures.size(), i + across))) {
                figure(figure, x, width, height);
                x += width + GAP;
            }
            pages.down(height + GAP);
        }
    }

    private void figure(Figure figure, float x, float width, float height) throws IOException {
        float room = width - 2 * GAP;
        pages.box(x, pages.y() - height, width, height, PdfPages.FILL);
        pages.text(pages.typeface(false).cut(filled(figure.label()), LABEL, room), x + GAP, pages.y() - GAP * 0.8f - LABEL, LABEL, false, PdfPages.SOFT);
        PdfTypeface strong = pages.typeface(true);
        String value = strong.known(filled(figure.text()));
        // Long figures get smaller letters, because a figure that is cut off would be misread.
        float size = Math.clamp(HEADING * room / Math.max(1, strong.width(value, HEADING)), LABEL, HEADING * 0.8f);
        if (strong.width(value, size) > room) {
            throw new IllegalArgumentException("'" + value + "' is too long for a key figure. Use a text instead");
        }
        pages.text(value, x + GAP, pages.y() - height + GAP, size, true, PdfPages.INK);
    }
}
