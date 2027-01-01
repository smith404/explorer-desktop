// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.engine.query.PlainValues;
import com.explorerdesktop.engine.query.TemplateTarget;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Fills in a Word file. The text, headers, footers and notes are templates; everything else is copied as it is. */
final class WordTemplate implements OfficeTemplate {

    private static final Pattern FILLED = Pattern.compile("word/(document|header\\d*|footer\\d*|footnotes|endnotes)\\.xml");
    /** About 20,000 rows of a small table, or 400 pages. Word opens larger documents so slowly that they are of no use. */
    private static final int MAX_LENGTH = 8_000_000;
    private static final Pattern PICTURE_NUMBER = Pattern.compile("(<wp:docPr\\b[^>]*?\\bid=\")\\d+");
    /** Names that Word gives to paragraphs, which must differ and may be left out. */
    private static final Pattern PARAGRAPH_NAMES = Pattern.compile(" w14:(paraId|textId)=\"[^\"]*\"");
    /** The start of a paragraph or row, and the start and end of what holds them. */
    private static final Pattern MARKS = Pattern.compile("<(/)?(?:w:(?:p|tr)(?=[ >/])|(w:(?:tbl|tc|hdr|ftr|txbxContent|footnote|endnote))(?=[ >]))");
    private final OfficeFile file;
    private final Map<String, PlacedTemplate> templates = new LinkedHashMap<>();

    WordTemplate(OfficeFile file) {
        this.file = file;
        file.requireTagsOnlyIn(FILLED);
        file.parts().keySet().stream().filter(name -> FILLED.matcher(name).matches()).forEach(name -> {
            Element root = Xml.parse(file.parts().get(name)).getDocumentElement();
            if (!root.getTagName().startsWith("w:")) {
                throw new IllegalArgumentException("The file is not in the usual format. Open it in Word and save it as a Word document (.docx)");
            }
            TagPlacer.placeTags(root);
            PlacedTemplate template = new PlacedTemplate();
            template.out().append(Xml.HEADER.strip());
            write(root, template, "The document");
            templates.put(name, template.parse());
        });
    }

    private static void write(Element element, PlacedTemplate to, String place) {
        if (element.getTagName().equals(TagPlacer.TAG)) {
            to.tag(element.getAttribute(TagPlacer.CODE), element.getAttribute(TagPlacer.PLACE));
            return;
        }
        Object kept = element.getUserData(TagPlacer.PLACE);
        String here = kept == null ? place : kept.toString();
        Xml.open(element, to.out());
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element inner) {
                write(inner, to, here);
            } else if (child.getNodeValue() != null && element.getTagName().equals(TagPlacer.TEXT)) {
                to.mixed(child.getNodeValue(), WordTemplate::oneLine, here);
            } else if (child.getNodeType() == Node.TEXT_NODE) {
                // Braces outside of text are not tags.
                to.out().append(oneLine(child.getNodeValue()).replace("{", "&#123;"));
            }
        }
        Xml.close(element, to.out());
    }

    private static String oneLine(String text) {
        return Xml.escape(text).replace('\n', ' ');
    }

    @Override
    public DocumentFormat format() {
        return DocumentFormat.WORD;
    }

    @Override
    public List<Field> fields() {
        return templates.values().stream().flatMap(t -> t.fields().stream()).toList();
    }

    @Override
    public void fill(Map<String, Object> values, OutputStream out) throws IOException {
        Map<String, byte[]> filled = new HashMap<>();
        int[] picture = {0};
        templates.forEach((name, template) -> {
            Writer writer = new Writer();
            template.render(values, writer);
            filled.put(name, tidy(writer.text, picture).getBytes(StandardCharsets.UTF_8));
        });
        file.write(filled, out);
    }

    private static String tidy(StringBuilder text, int[] picture) {
        String tidy = PARAGRAPH_NAMES.matcher(complete(text)).replaceAll("");
        return PICTURE_NUMBER.matcher(tidy).replaceAll((MatchResult m) -> Matcher.quoteReplacement(m.group(1) + ++picture[0]));
    }

    /**
     * Puts right what Word does not accept once rows or paragraphs have been left out: a table needs a row, and a cell, header or text box
     * must end with a paragraph.
     */
    private static StringBuilder complete(StringBuilder text) {
        StringBuilder out = new StringBuilder(text.length() + 64);
        Deque<Holder> open = new ArrayDeque<>();
        Matcher mark = MARKS.matcher(text);
        int from = 0;
        while (mark.find()) {
            out.append(text, from, mark.start());
            from = mark.start();
            Holder holder = open.peek();
            if (mark.group(2) == null) {
                if (holder != null) {
                    holder.complete = true;
                }
            } else if (mark.group(1) == null) {
                open.push(new Holder(TagPlacer.TABLE.equals(mark.group(2)), out.length()));
            } else {
                from = finish(open.pop(), out, mark);
                if (holder != null && holder.table && !open.isEmpty()) {
                    open.peek().complete = false;
                }
            }
        }
        return out.append(text, from, text.length());
    }

    /** Returns where copying goes on. */
    private static int finish(Holder holder, StringBuilder out, Matcher end) {
        if (holder.table && !holder.complete) {
            out.setLength(holder.start);
            return end.end();
        }
        if (!holder.complete) {
            out.append("<w:p/>");
        }
        return end.start();
    }

    /** A table, or something that holds text. */
    private static final class Holder {

        private final boolean table;
        private final int start;
        private boolean complete;

        Holder(boolean table, int start) {
            this.table = table;
            this.start = start;
        }
    }

    /** Collects the XML of one part. */
    private static final class Writer implements TemplateTarget {

        private final StringBuilder text = new StringBuilder();

        @Override
        public void text(String part) {
            text.append(part.replace("\n", ""));
            if (text.length() > MAX_LENGTH) {
                throw new IllegalArgumentException("The document would be too large for Word. Show fewer rows, or use Excel");
            }
        }

        @Override
        public void value(Object value) {
            text.append(Xml.escape(PlainValues.text(value)).replace("\r", "").replace("\n", "</w:t><w:br/><w:t xml:space=\"preserve\">"));
        }
    }
}
