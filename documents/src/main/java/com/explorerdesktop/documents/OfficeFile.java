// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** The parts of a Word or Excel file. Reading one refuses everything that could run, or fetch something, when a document is opened. */
final class OfficeFile {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int MAX_PARTS = 2_000;
    private static final long MAX_UNPACKED = 60L * 1024 * 1024;
    private static final String TYPES = "[Content_Types].xml";
    private static final String RELATIONSHIPS = ".rels";
    private static final Pattern FETCHING_FIELD = Pattern.compile("\\b(DDE|DDEAUTO|INCLUDETEXT|INCLUDEPICTURE|IMPORT|LINK|DATABASE|MACROBUTTON)\\b");
    private static final Pattern TAG = Pattern.compile("\\{\\{|\\{%");
    private static final Pattern MARKUP = Pattern.compile("<[^>]*>");
    private final Map<String, byte[]> parts;

    /** Something that a template cannot have. */
    private record Refused(Pattern part, String reason) {
        Refused(String part, String reason) {
            this(Pattern.compile(part, Pattern.CASE_INSENSITIVE), reason);
        }
    }

    private static final List<Refused> REFUSED = List.of(
            new Refused(".*(vbaProject|macrosheets/).*", "It contains macros. Save it as an ordinary .docx or .xlsx file"),
            new Refused(".*(activeX|ctrlProps|customUI|webextension).*", "It contains controls or add-ins. Remove them"),
            new Refused(".*(externalLinks/|connections\\.xml|queryTables/).*", "It is linked to other files or data. Break the links under Data, then save it again"),
            new Refused(".*(pivotTables|pivotCache).*", "It contains a PivotTable, which would keep showing the figures of the template. Use a table or formulas"),
            new Refused(".*chartEx.*", "It contains a chart type that cannot be updated, such as a waterfall, treemap or histogram. Use a column, line, area, pie or scatter chart"),
            new Refused(".*embeddings/(?!.*\\.xlsx$).*", "It contains an embedded file. Remove it"));

    private OfficeFile(Map<String, byte[]> parts) {
        this.parts = parts;
    }

    /** @throws IllegalArgumentException with an explanation if it is not a safe Word or Excel file */
    static OfficeFile read(byte[] data) {
        if (data.length > MAX_BYTES) {
            throw new IllegalArgumentException("The file is larger than 5 MB. Make its pictures smaller");
        }
        if (data.length < 4 || data[0] != 'P' || data[1] != 'K') {
            throw new IllegalArgumentException("Use a .docx or .xlsx file without a password");
        }
        OfficeFile file = unpack(data, MAX_UNPACKED);
        file.requireSafe();
        return file;
    }

    /** Opens a file that this application made. */
    static OfficeFile reopen(byte[] data) {
        return unpack(data, Integer.MAX_VALUE);
    }

    private static OfficeFile unpack(byte[] data, long most) {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        long left = most;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.isDirectory()) {
                    byte[] content = zip.readNBytes((int) Math.min(left + 1, Integer.MAX_VALUE - 8L));
                    left -= content.length;
                    if (left < 0 || parts.size() >= MAX_PARTS || parts.put(entry.getName(), content) != null) {
                        throw new IllegalArgumentException("The file is too large or damaged");
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("The file is damaged. Open it in Office and save it again", e);
        }
        return new OfficeFile(parts);
    }

    DocumentFormat format() {
        if (parts.containsKey(TYPES) && parts.containsKey("word/document.xml")) {
            return DocumentFormat.WORD;
        }
        if (parts.containsKey(TYPES) && parts.containsKey("xl/workbook.xml")) {
            return DocumentFormat.EXCEL;
        }
        throw new IllegalArgumentException("Use a .docx or .xlsx file");
    }

    private void requireSafe() {
        format();
        for (Refused refused : REFUSED) {
            if (parts.keySet().stream().anyMatch(name -> refused.part().matcher(name).matches())) {
                throw new IllegalArgumentException(refused.reason());
            }
        }
        if (text(TYPES).contains("macroEnabled")) {
            throw new IllegalArgumentException(REFUSED.getFirst().reason());
        }
        parts.keySet().stream().filter(name -> name.endsWith(RELATIONSHIPS)).toList().forEach(this::checkLinks);
        parts.keySet().stream().filter(name -> name.startsWith("word/") && name.endsWith(".xml")).forEach(this::checkFields);
        parts.entrySet().stream().filter(part -> part.getKey().endsWith(".xlsx")).forEach(part -> read(part.getValue()));
    }

    /** People may follow a link. Anything else outside the file would be fetched without asking. */
    private void checkLinks(String part) {
        Document document = Xml.parse(parts.get(part));
        boolean changed = false;
        for (Element link : Xml.all(document, "Relationship")) {
            String target = link.getAttribute("Target");
            boolean external = "External".equalsIgnoreCase(link.getAttribute("TargetMode"));
            if (external && link.getAttribute("Type").endsWith("/attachedTemplate")) {
                // Word notes which of its own templates a document was started from. It is not needed.
                link.getParentNode().removeChild(link);
                changed = true;
            } else if (external && !(link.getAttribute("Type").endsWith("/hyperlink") && target.matches("(?i)(https?|mailto):.*"))) {
                throw new IllegalArgumentException("It is linked to something outside the file (%s). Put a copy in the file, or remove it".formatted(target));
            }
        }
        if (changed) {
            parts.put(part, Xml.write(document));
            Document settings = Xml.parse(parts.get("word/settings.xml"));
            Xml.all(settings, "w:attachedTemplate").forEach(e -> e.getParentNode().removeChild(e));
            parts.put("word/settings.xml", Xml.write(settings));
        }
    }

    private void checkFields(String part) {
        Document document = Xml.parse(parts.get(part));
        String fields = Xml.all(document, "w:instrText").stream().map(Element::getTextContent).collect(Collectors.joining())
                + Xml.all(document, "w:fldSimple").stream().map(f -> " " + f.getAttribute("w:instr")).collect(Collectors.joining());
        if (FETCHING_FIELD.matcher(fields).find()) {
            throw new IllegalArgumentException("It contains a field that reads other files or runs something. Remove it");
        }
    }

    /** @param allowed parts where tags are filled in */
    void requireTagsOnlyIn(Pattern allowed) {
        parts.keySet().stream().filter(name -> name.endsWith(".xml") && name.matches("(word|xl)/.*") && !allowed.matcher(name).matches()).forEach(name -> {
            if (TAG.matcher(words(name)).find()) {
                throw new IllegalArgumentException("There is a tag in a place that cannot be filled in, such as a chart title or a comment (%s)".formatted(name)
                        + (name.startsWith("xl/") ? ". Put it in a cell, and link the title or text box to that cell" : ""));
            }
        });
    }

    private String words(String part) {
        if (part.contains("/charts/")) {
            // A chart also holds a copy of the cells it shows, where tags are fine.
            return Xml.all(Xml.parse(parts.get(part)), "a:t").stream().map(Element::getTextContent).collect(Collectors.joining());
        }
        return MARKUP.matcher(text(part)).replaceAll("");
    }

    Map<String, byte[]> parts() {
        return parts;
    }

    private String text(String part) {
        return new String(parts.get(part), StandardCharsets.UTF_8);
    }

    /** @param changed parts to write in place of the ones in this file */
    void write(Map<String, byte[]> changed, OutputStream out) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(out);
        for (Map.Entry<String, byte[]> part : parts.entrySet()) {
            zip.putNextEntry(new ZipEntry(part.getKey()));
            zip.write(changed.getOrDefault(part.getKey(), part.getValue()));
            zip.closeEntry();
        }
        zip.finish();
    }
}
