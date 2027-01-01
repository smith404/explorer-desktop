// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.documents.Formulas.Parsed;
import com.explorerdesktop.engine.query.PlainValues;
import com.explorerdesktop.engine.query.TemplateTarget;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTRst;

/** Writes the rows of one sheet again, from the rows of its template. */
final class SheetWriter implements TemplateTarget {

    /** What a workbook can hold before making it takes too much memory. */
    static final int MAX_CELLS = 500_000;
    private static final int MAX_TEXT = 32_767;
    /** Excel keeps 15 digits, so longer numbers, which are nearly always references, are written as text. */
    private static final long LARGEST_EXACT = 999_999_999_999_999L;
    private final XSSFSheet sheet;
    private final Map<Integer, SourceRow> source = new HashMap<>();
    private final List<CellRangeAddress> merged;
    private final RowMap map;
    private final List<NewRow> rows = new ArrayList<>();
    private final List<Later> later = new ArrayList<>();
    private final Deque<Integer> turns = new ArrayDeque<>();
    private final Map<Short, XSSFCellStyle> dates = new HashMap<>();
    private final StringBuilder mark = new StringBuilder();
    private char marking;
    private XSSFRow row;
    private SourceCell cell;
    private final List<Object> content = new ArrayList<>();
    private int cells;

    private record SourceRow(short height, boolean ownHeight, boolean hidden, XSSFCellStyle style, Map<Integer, SourceCell> cells) {
    }

    /** @param formula null for anything but a formula */
    private record SourceCell(int column, CellType type, XSSFCellStyle style, Object value, Parsed formula) {
    }

    /** @param turns the turn of each loop that the row is in */
    private record NewRow(int templateRow, String turns) {
    }

    /** A formula that can be written once all rows are known. */
    private record Later(XSSFCell cell, Parsed formula, String turns) {
    }

    SheetWriter(XSSFSheet sheet, Formulas formulas) {
        this.sheet = sheet;
        this.map = new RowMap(sheet.getLastRowNum() + 1);
        this.merged = new ArrayList<>(sheet.getMergedRegions());
        for (Row r : sheet) {
            Map<Integer, SourceCell> all = new TreeMap<>();
            r.forEach(c -> all.put(c.getColumnIndex(), copy((XSSFCell) c, formulas)));
            XSSFRow from = (XSSFRow) r;
            source.put(r.getRowNum(), new SourceRow(from.getHeight(), from.getCTRow().getCustomHeight(), from.getZeroHeight(), from.getRowStyle(), all));
        }
    }

    static Parsed formula(XSSFCell cell, Formulas formulas) {
        if (cell.isPartOfArrayFormulaGroup()) {
            throw new IllegalArgumentException(ExcelFiller.placeOf(cell) + ": array formulas cannot be adjusted when rows are added. Use an ordinary formula, such as SUMPRODUCT");
        }
        return formulas.read(cell.getCellFormula(), FormulaType.CELL, cell.getSheet().getWorkbook().getSheetIndex(cell.getSheet()), cell.getRowIndex(),
                ExcelFiller.placeOf(cell));
    }

    private static SourceCell copy(XSSFCell cell, Formulas formulas) {
        Object value = switch (cell.getCellType()) {
            case NUMERIC -> cell.getNumericCellValue();
            case STRING -> ExcelTemplate.isTagged(cell) ? null : words(cell);
            case BOOLEAN -> cell.getBooleanCellValue();
            case ERROR -> cell.getErrorCellValue();
            default -> null;
        };
        return new SourceCell(cell.getColumnIndex(), cell.getCellType(), cell.getCellStyle(), value,
                cell.getCellType() == CellType.FORMULA ? formula(cell, formulas) : null);
    }

    /** A copy, because the workbook forgets a text when the last cell with it is removed. */
    private static Object words(XSSFCell cell) {
        XSSFRichTextString text = cell.getRichStringCellValue();
        return text.hasFormatting() ? text.getCTRst().copy() : text.getString();
    }

    XSSFSheet sheet() {
        return sheet;
    }

    RowMap map() {
        return map;
    }

    @Override
    public boolean fillsOnce(String start) {
        // A table without rows keeps one empty row, because Excel tables, formulas and charts need something to refer to.
        return start.indexOf(ExcelTemplate.ROW_TAG) == 0;
    }

    @Override
    public void enter(int turn) {
        turns.addLast(turn);
    }

    @Override
    public void leave() {
        turns.removeLast();
    }

    @Override
    public void value(Object value) {
        content.add(value);
    }

    @Override
    public void text(String text) {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case ExcelTemplate.ROW, ExcelTemplate.CELL -> {
                    addWords(words);
                    marking = c;
                }
                case ExcelTemplate.END -> endMark();
                case ExcelTemplate.NEW_LINE -> words.append('\n');
                case ExcelTemplate.ROW_TAG, '\n' -> { }
                default -> (marking == 0 ? words : mark).append(c);
            }
        }
        addWords(words);
    }

    private void addWords(StringBuilder words) {
        if (!words.isEmpty()) {
            content.add(words.toString());
            words.setLength(0);
        }
    }

    private void endMark() {
        int number = Integer.parseInt(mark.toString());
        writeCell();
        if (marking == ExcelTemplate.ROW) {
            startRow(number);
        } else {
            cell = source.get(rows.getLast().templateRow()).cells().get(number);
        }
        mark.setLength(0);
        marking = 0;
    }

    private void startRow(int templateRow) {
        if (rows.isEmpty()) {
            clear();
        }
        NewRow made = new NewRow(templateRow, String.join(".", turns.stream().map(String::valueOf).toList()));
        rows.add(made);
        row = sheet.createRow(map.add(templateRow, made.turns()));
        SourceRow from = source.get(templateRow);
        if (from == null) {
            return;
        }
        cells += from.cells().size();
        if (cells > MAX_CELLS) {
            throw new IllegalArgumentException("The document would have more than %,d cells. Show fewer rows, or save the result itself as Excel".formatted(MAX_CELLS));
        }
        if (from.ownHeight()) {
            row.setHeight(from.height());
        }
        row.setZeroHeight(from.hidden());
        if (from.style() != null) {
            row.setRowStyle(from.style());
        }
        from.cells().values().forEach(c -> writeFixed(c, made.turns()));
    }

    private void clear() {
        for (int i = sheet.getNumMergedRegions() - 1; i >= 0; i--) {
            sheet.removeMergedRegion(i);
        }
        for (int i = sheet.getLastRowNum(); i >= 0; i--) {
            if (sheet.getRow(i) != null) {
                sheet.removeRow(sheet.getRow(i));
            }
        }
    }

    private void writeFixed(SourceCell from, String path) {
        XSSFCell to = row.createCell(from.column());
        to.setCellStyle(from.style());
        switch (from.value()) {
            case null -> { }
            case Double number -> to.setCellValue(number);
            case String text -> to.setCellValue(text);
            case CTRst formatted -> to.setCellValue(new XSSFRichTextString((CTRst) formatted.copy()));
            case Boolean yes -> to.setCellValue(yes);
            case Byte error -> to.setCellErrorValue(error);
            default -> throw new IllegalStateException("Unexpected value");
        }
        if (from.formula() != null) {
            later.add(new Later(to, from.formula(), path));
        }
    }

    /** Writes what was collected for a cell with tags. One value on its own keeps its type, so that Excel can calculate with it. */
    private void writeCell() {
        if (cell != null) {
            XSSFCell to = row.getCell(cell.column());
            Object value = content.isEmpty() ? null : content.size() == 1 ? PlainValues.single(content.getFirst())
                    : content.stream().map(PlainValues::text).reduce("", String::concat);
            write(to, value);
        }
        cell = null;
        content.clear();
    }

    private void write(XSSFCell to, Object value) {
        switch (value) {
            case null -> to.setBlank();
            case Boolean yes -> to.setCellValue(yes);
            case Long number when Math.abs(number) > LARGEST_EXACT -> to.setCellValue(number.toString());
            case Number number -> to.setCellValue(number.doubleValue());
            case LocalDate date -> {
                to.setCellValue(date);
                showAsDate(to, "d mmm yyyy");
            }
            case LocalDateTime time -> {
                to.setCellValue(time);
                showAsDate(to, "d mmm yyyy hh:mm");
            }
            case Object other -> {
                String text = PlainValues.text(other);
                if (text.length() > MAX_TEXT) {
                    throw new IllegalArgumentException("%s has text that is longer than the %,d characters Excel allows".formatted(ExcelFiller.placeOf(to), MAX_TEXT));
                }
                // Written as text even if it starts with an equals sign, so data never becomes a formula.
                to.setCellValue(text);
            }
        }
    }

    /** Leaves the format that the template gives the cell, if that is one for dates. */
    private void showAsDate(XSSFCell to, String format) {
        XSSFCellStyle style = to.getCellStyle();
        if (!DateUtil.isADateFormat(style.getDataFormat(), style.getDataFormatString())) {
            to.setCellStyle(dates.computeIfAbsent(style.getIndex(), i -> {
                XSSFCellStyle copy = sheet.getWorkbook().createCellStyle();
                copy.cloneStyleFrom(style);
                copy.setDataFormat(sheet.getWorkbook().createDataFormat().getFormat(format));
                return copy;
            }));
        }
    }

    /** Ends the sheet. Returns where its rows went. */
    RowMap finish() {
        writeCell();
        if (rows.isEmpty()) {
            clear();
        }
        Map<Integer, List<CellRangeAddress>> starts = new HashMap<>();
        merged.forEach(m -> starts.computeIfAbsent(m.getFirstRow(), r -> new ArrayList<>()).add(m));
        for (int i = 0; i < rows.size(); i++) {
            for (CellRangeAddress area : starts.getOrDefault(rows.get(i).templateRow(), List.of())) {
                int last = area.getLastRow() == area.getFirstRow() ? i : Math.max(i, map.end(area.getLastRow(), rows.get(i).turns()));
                if (last > i || area.getLastColumn() > area.getFirstColumn()) {
                    sheet.addMergedRegionUnsafe(new CellRangeAddress(i, last, area.getFirstColumn(), area.getLastColumn()));
                }
            }
        }
        return map;
    }

    void writeFormulas(Formulas formulas, List<XSSFCell> written) {
        later.stream().sorted(Comparator.comparing((Later l) -> !l.turns().isEmpty())).forEach(l -> {
            l.cell().setCellFormula(formulas.adapt(l.formula(), l.turns()));
            written.add(l.cell());
        });
    }
}
