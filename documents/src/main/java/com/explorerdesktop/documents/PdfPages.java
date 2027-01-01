// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.engine.model.PdfLayout;
import java.awt.Color;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Adds things to a document from top to bottom, and starts a new page when one is full. */
final class PdfPages implements AutoCloseable {

    static final Color INK = new Color(0x19, 0x19, 0x19);
    static final Color SOFT = new Color(0x66, 0x66, 0x66);
    static final Color RULE = new Color(0xd0, 0xd0, 0xd0);
    static final Color FILL = new Color(0xf1, 0xf3, 0xf6);
    static final float LEFT = 48;
    static final float LEADING = 1.4f;
    private static final float TOP = 56;
    private static final float BOTTOM = 56;
    private static final float SMALL = 8;
    private static final float EDGE = 30;
    /** Enough for the 50,000 rows that a step can pass on. */
    private static final int MAX_PAGES = 3_000;
    private final PDDocument document;
    private final PDRectangle size;
    private final PdfTypeface regular;
    private final PdfTypeface bold;
    private PDPageContentStream out;
    private float y;

    PdfPages(PDDocument document, PdfLayout layout) throws IOException {
        this.document = document;
        PDRectangle paper = layout.paper() == PdfLayout.Paper.LETTER ? PDRectangle.LETTER : PDRectangle.A4;
        this.size = layout.landscape() ? new PDRectangle(paper.getHeight(), paper.getWidth()) : paper;
        this.regular = new PdfTypeface(document, "NotoSans-Regular.ttf");
        this.bold = new PdfTypeface(document, "NotoSans-Bold.ttf");
        newPage();
    }

    void newPage() throws IOException {
        if (document.getNumberOfPages() >= MAX_PAGES) {
            throw new IllegalArgumentException("The PDF would have more than %,d pages. Show fewer rows, or save the result as Excel".formatted(MAX_PAGES));
        }
        if (out != null) {
            out.close();
        }
        PDPage page = new PDPage(size);
        document.addPage(page);
        out = new PDPageContentStream(document, page);
        y = size.getHeight() - TOP;
    }

    float width() {
        return size.getWidth() - 2 * LEFT;
    }

    /** Where the next thing starts, counted from the bottom of the page. */
    float y() {
        return y;
    }

    void down(float distance) {
        y -= distance;
    }

    boolean atTop() {
        return y >= size.getHeight() - TOP;
    }

    boolean hasRoom(float height) {
        return y - height >= BOTTOM;
    }

    /** The most that fits on an empty page. */
    float fullHeight() {
        return size.getHeight() - TOP - BOTTOM;
    }

    /** Starts a new page if there is not enough room, unless this one is still empty. */
    void need(float height) throws IOException {
        if (!hasRoom(height) && !atTop()) {
            newPage();
        }
    }

    PdfTypeface typeface(boolean strong) {
        return strong ? bold : regular;
    }

    /** @param baseline the line that the letters stand on */
    void text(String text, float x, float baseline, float fontSize, boolean strong, Color color) throws IOException {
        if (text.isEmpty()) {
            return;
        }
        out.beginText();
        out.setFont(typeface(strong).font(), fontSize);
        out.setNonStrokingColor(color);
        out.newLineAtOffset(x, baseline);
        out.showText(text);
        out.endText();
    }

    /** Text that ends at a position. */
    void textBefore(String text, float right, float baseline, float fontSize, boolean strong, Color color) throws IOException {
        text(text, right - typeface(strong).width(text, fontSize), baseline, fontSize, strong, color);
    }

    /** Text that goes on over as many lines and pages as it needs. */
    void paragraph(String text, float fontSize, boolean strong) throws IOException {
        for (String line : typeface(strong).wrap(text, fontSize, width(), Integer.MAX_VALUE - 1)) {
            need(fontSize * LEADING);
            text(line, LEFT, y - fontSize, fontSize, strong, INK);
            down(fontSize * LEADING);
        }
    }

    void line(float fromX, float fromY, float toX, float toY, float thickness, Color color) throws IOException {
        out.setStrokingColor(color);
        out.setLineWidth(thickness);
        out.moveTo(fromX, fromY);
        out.lineTo(toX, toY);
        out.stroke();
    }

    /** A line through several points, given as x and y in turn. */
    void path(List<float[]> points, float thickness, Color color) throws IOException {
        out.setStrokingColor(color);
        out.setLineWidth(thickness);
        out.setLineJoinStyle(1);
        out.setLineCapStyle(1);
        out.moveTo(points.getFirst()[0], points.getFirst()[1]);
        for (float[] point : points.subList(1, points.size())) {
            out.lineTo(point[0], point[1]);
        }
        out.stroke();
    }

    void box(float x, float bottom, float width, float height, Color color) throws IOException {
        out.setNonStrokingColor(color);
        out.addRect(x, bottom, width, height);
        out.fill();
    }

    /** Adds what is on every page. The number of pages is only known at the end. */
    void finish(String header, String footer) throws IOException {
        out.close();
        int pages = document.getNumberOfPages();
        for (int i = 0; i < pages; i++) {
            out = new PDPageContentStream(document, document.getPage(i), AppendMode.APPEND, true, true);
            String number = "Page " + (i + 1) + " of " + pages;
            text(regular.cut(header, SMALL, width()), LEFT, size.getHeight() - EDGE - SMALL, SMALL, false, SOFT);
            text(regular.cut(footer, SMALL, width() - regular.width(number, SMALL) - LEFT), LEFT, EDGE, SMALL, false, SOFT);
            textBefore(number, LEFT + width(), EDGE, SMALL, false, SOFT);
            out.close();
        }
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
