// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.io.IOException;
import java.io.InputStream;
import java.lang.Character.UnicodeScript;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/** A font that is stored in the document, so that it looks the same everywhere. It has Latin, Greek and Cyrillic letters. Scripts whose letters change shape when joined are left out. */
final class PdfTypeface {

    private static final String UNKNOWN = "?";
    private static final int UNITS = 1000;
    private final PDFont font;
    /** Widths of characters in thousandths of the size, or -1 for those that the font does not have. */
    private final Map<Integer, Float> widths = new HashMap<>();

    PdfTypeface(PDDocument document, String file) throws IOException {
        try (InputStream data = PdfTypeface.class.getResourceAsStream(file)) {
            TrueTypeFont letters = new TTFParser().parse(new RandomAccessReadBuffer(data));
            document.registerTrueTypeFontForClosing(letters);
            // The rules for joining letters are only needed by scripts that are not used here, and make a large table ten times slower.
            letters.setEnableGsub(false);
            font = PDType0Font.load(document, letters, true);
        }
    }

    PDFont font() {
        return font;
    }

    /** The text with a question mark for each character that the font does not have. */
    String known(String text) {
        StringBuilder result = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            if (Character.isWhitespace(c) || c == '\u00a0') {
                result.append(' ');
            } else if (!Character.isISOControl(c) && Character.getType(c) != Character.FORMAT) {
                result.append(advance(c) < 0 ? UNKNOWN : Character.toString(c));
            }
        });
        return result.toString();
    }

    /** @param text made by {@link #known} */
    float width(String text, float size) {
        return (float) text.codePoints().mapToDouble(this::advance).sum() * size / UNITS;
    }

    private float advance(int character) {
        return widths.computeIfAbsent(character, c -> {
            if (UnicodeScript.of(c) == UnicodeScript.DEVANAGARI) {
                return -1f;
            }
            try {
                return font.getStringWidth(Character.toString(c));
            } catch (IllegalArgumentException | IOException e) {
                return -1f;
            }
        });
    }

    /** Breaks text into lines, between words if they fit. Lines past the most allowed are left out, and end in dots. */
    List<String> wrap(String text, float size, float width, int most) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.strip().split("\\R", -1)) {
            wrapParagraph(known(paragraph).strip(), size, width, most, lines);
        }
        if (lines.size() > most) {
            List<String> kept = new ArrayList<>(lines.subList(0, most));
            kept.set(most - 1, cut(kept.getLast() + " …", size, width));
            return kept;
        }
        return lines;
    }

    private void wrapParagraph(String text, float size, float width, int most, List<String> lines) {
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" +")) {
            String longer = line.isEmpty() ? word : line + " " + word;
            if (width(longer, size) <= width) {
                line.setLength(0);
                line.append(longer);
                continue;
            }
            if (!line.isEmpty()) {
                lines.add(line.toString());
                line.setLength(0);
            }
            String rest = word;
            while (width(rest, size) > width && lines.size() <= most) {
                int fits = fitting(rest, size, width);
                lines.add(rest.substring(0, fits));
                rest = rest.substring(fits);
            }
            line.append(rest);
            if (lines.size() > most) {
                return;
            }
        }
        lines.add(line.toString());
    }

    /** How much of a text fits, which is always at least one character. */
    private int fitting(String text, float size, float width) {
        float used = 0;
        int position = 0;
        while (position < text.length()) {
            int character = text.codePointAt(position);
            used += advance(character) * size / UNITS;
            if (used > width && position > 0) {
                break;
            }
            position += Character.charCount(character);
        }
        return position;
    }

    /** The text on one line, with dots at the end if it is too long. */
    String cut(String text, float size, float width) {
        String one = known(text).strip();
        if (width(one, size) <= width) {
            return one;
        }
        return one.substring(0, fitting(one, size, Math.max(0, width - width("…", size)))).strip() + "…";
    }
}
