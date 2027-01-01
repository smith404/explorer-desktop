// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Fills in an Excel file. Cells are templates, and the rows between two tags are repeated or left out as a whole. */
final class ExcelTemplate implements OfficeTemplate {

    /** Marks in the text of a sheet. None of these characters can be in a workbook. */
    static final char ROW = '\u0001';
    static final char CELL = '\u0002';
    static final char END = '\u0003';
    static final char NEW_LINE = '\u0004';
    /** After a tag that stands between rows, and not in the text of a cell. */
    static final char ROW_TAG = '\u0005';
    private static final Pattern FILLED = Pattern.compile("xl/(sharedStrings|worksheets/sheet\\d+)\\.xml");
    private static final int MAX_ROWS = 5_000;
    private static final String COLUMN = "c";
    private static final String NUMBER = "r";
    private final byte[] data;
    private final Map<String, PlacedTemplate> sheets = new LinkedHashMap<>();

    ExcelTemplate(OfficeFile file, byte[] data) {
        this.data = data;
        file.requireTagsOnlyIn(FILLED);
        try (XSSFWorkbook book = open()) {
            for (int i = 0; i < book.getNumberOfSheets(); i++) {
                XSSFSheet sheet = book.getSheetAt(i);
                if (hasTags(sheet)) {
                    sheets.put(sheet.getSheetName(), template(sheet));
                }
            }
            // Finds formulas that could not be adjusted now, while someone can still change them.
            new ExcelFiller(book, sheets);
        } catch (IOException e) {
            throw new IllegalArgumentException("The file is damaged. Open it in Excel and save it again", e);
        }
    }

    private XSSFWorkbook open() throws IOException {
        try {
            return new XSSFWorkbook(new ByteArrayInputStream(data));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("The file could not be read. Open it in Excel and save it as an Excel workbook (.xlsx)", e);
        }
    }

    static boolean isTagged(Cell cell) {
        if (cell.getCellType() != CellType.STRING) {
            return false;
        }
        String text = cell.getStringCellValue();
        return text.contains("{{") || text.contains("{%");
    }

    private static boolean hasTags(XSSFSheet sheet) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (isTagged(cell)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Describes a sheet as a table in the way that Word does, so that tags are placed by the same rules in both. */
    private static PlacedTemplate template(XSSFSheet sheet) {
        if (sheet.getLastRowNum() >= MAX_ROWS) {
            throw new IllegalArgumentException("%s: a sheet with tags can have at most %,d rows in the template. Delete the empty rows below the content"
                    .formatted(sheet.getSheetName(), MAX_ROWS));
        }
        Document document = Xml.empty();
        Element table = document.createElement(TagPlacer.TABLE);
        document.appendChild(table);
        for (int i = 0; i <= sheet.getLastRowNum(); i++) {
            Element row = document.createElement(TagPlacer.ROW);
            row.setAttribute(NUMBER, String.valueOf(i));
            table.appendChild(row);
            if (sheet.getRow(i) != null) {
                sheet.getRow(i).forEach(cell -> describe(cell, row));
            }
        }
        TagPlacer.placeTags(table);
        PlacedTemplate template = new PlacedTemplate();
        Xml.children(table).forEach(child -> write(child, template));
        return template.parse();
    }

    private static void describe(Cell cell, Element row) {
        if (cell.getCellType() == CellType.BLANK) {
            return;
        }
        Document document = row.getOwnerDocument();
        Element described = document.createElement(TagPlacer.CELL);
        described.setAttribute(COLUMN, String.valueOf(cell.getColumnIndex()));
        row.appendChild(described);
        if (isTagged(cell)) {
            Element paragraph = document.createElement(TagPlacer.PARAGRAPH);
            paragraph.setAttribute(TagPlacer.PLACE, cell.getSheet().getSheetName() + "!" + new CellReference(cell).formatAsString(false));
            Element text = document.createElement(TagPlacer.TEXT);
            text.setTextContent(cell.getStringCellValue());
            Element run = document.createElement(TagPlacer.RUN);
            run.appendChild(text);
            paragraph.appendChild(run);
            described.appendChild(paragraph);
        } else {
            described.appendChild(document.createElement("content"));
        }
    }

    private static void write(Element element, PlacedTemplate to) {
        switch (element.getTagName()) {
            case TagPlacer.TAG -> {
                to.tag(element.getAttribute(TagPlacer.CODE), element.getAttribute(TagPlacer.PLACE));
                to.out().append(element.getParentNode().getNodeName().equals(TagPlacer.TABLE) ? String.valueOf(ROW_TAG) : "");
            }
            case TagPlacer.ROW -> {
                to.out().append(ROW).append(element.getAttribute(NUMBER)).append(END);
                Xml.children(element).forEach(child -> write(child, to));
            }
            case TagPlacer.CELL -> {
                if (Xml.all(element, "content").isEmpty()) {
                    to.out().append(CELL).append(element.getAttribute(COLUMN)).append(END);
                    Xml.children(element).forEach(child -> write(child, to));
                }
            }
            case TagPlacer.TEXT -> to.mixed(element.getTextContent(), text -> text.replace('\n', NEW_LINE), placeOf(element));
            default -> Xml.children(element).forEach(child -> write(child, to));
        }
    }

    private static String placeOf(Element text) {
        Node paragraph = text;
        while (!paragraph.getNodeName().equals(TagPlacer.PARAGRAPH)) {
            paragraph = paragraph.getParentNode();
        }
        return TagPlacer.placeOf((Element) paragraph);
    }

    @Override
    public DocumentFormat format() {
        return DocumentFormat.EXCEL;
    }

    @Override
    public List<Field> fields() {
        return sheets.values().stream().flatMap(t -> t.fields().stream()).toList();
    }

    @Override
    public void fill(Map<String, Object> values, OutputStream out) throws IOException {
        try (XSSFWorkbook book = open()) {
            new ExcelFiller(book, sheets).fill(values, out);
        }
    }
}
