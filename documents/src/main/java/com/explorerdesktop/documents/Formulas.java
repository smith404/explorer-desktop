// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaParser;
import org.apache.poi.ss.formula.FormulaRenderer;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.formula.NameIdentifier;
import org.apache.poi.ss.formula.SheetIdentifier;
import org.apache.poi.ss.formula.ptg.Area3DPxg;
import org.apache.poi.ss.formula.ptg.AreaErrPtg;
import org.apache.poi.ss.formula.ptg.AreaPtg;
import org.apache.poi.ss.formula.ptg.AreaPtgBase;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.formula.ptg.Pxg;
import org.apache.poi.ss.formula.ptg.RefErrorPtg;
import org.apache.poi.ss.formula.ptg.RefPtgBase;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** Changes the cells that formulas refer to after rows were repeated or left out. */
final class Formulas {

    /** Functions that fetch something from outside the workbook, or run something. */
    private static final Pattern FETCHING = Pattern.compile("(?i)\\b(WEBSERVICE|RTD|CALL|REGISTER\\.ID|EXEC|IMAGE)\\s*\\(");
    private static final int LAST_ROW = 1_048_575;
    private final XSSFWorkbook workbook;
    private final XSSFEvaluationWorkbook book;
    /** By name of the sheet. Sheets without tags are not in it. */
    private final Map<String, RowMap> maps = new HashMap<>();

    /** A formula that was read before anything moved. */
    record Parsed(String text, List<Ptg> parts, String sheet) {
    }

    Formulas(XSSFWorkbook workbook) {
        this.workbook = workbook;
        this.book = XSSFEvaluationWorkbook.create(workbook);
    }

    void moved(String sheet, RowMap map) {
        maps.put(sheet, map);
    }

    /**
     * Reads a formula.
     *
     * @param place where it is, for messages
     * @throws IllegalArgumentException if it does something a document must not do, or uses something too new to be understood
     */
    Parsed read(String formula, FormulaType type, int sheet, int row, String place) {
        if (FETCHING.matcher(formula).find()) {
            throw new IllegalArgumentException(place + ": the formula uses a function that reaches outside the workbook. Remove it");
        }
        try {
            return new Parsed(formula, List.of(FormulaParser.parse(formula, book, type, sheet, row)), sheet < 0 ? "" : workbook.getSheetName(sheet));
        } catch (FormulaParseException | IllegalStateException | IllegalArgumentException e) {
            throw new IllegalArgumentException("%s: the formula '%s' cannot be adjusted when rows are added. Use a simpler one".formatted(place, formula), e);
        }
    }

    /** @param turns the loops the formula is in. Fixed rows, such as {@code $B$5}, still refer to all turns */
    String adapt(Parsed formula, String turns) {
        return adapt(formula, turns, false);
    }

    /** For the data of a chart, where one cell that was repeated becomes all of its rows. */
    String adaptSeries(Parsed formula) {
        return adapt(formula, RowMap.OUTSIDE, true);
    }

    private String adapt(Parsed formula, String turns, boolean widen) {
        Ptg[] parts = formula.parts().stream().map(Ptg::copy).toArray(Ptg[]::new);
        boolean changed = false;
        for (int i = 0; i < parts.length; i++) {
            RowMap map = maps.get(parts[i] instanceof Pxg other && other.getSheetName() != null ? other.getSheetName() : formula.sheet());
            if (map != null && parts[i] instanceof RefPtgBase cell) {
                parts[i] = cell(cell, map, turns, widen);
                changed = true;
            } else if (map != null && parts[i] instanceof AreaPtgBase area) {
                parts[i] = area(area, map, turns);
                changed = true;
            }
        }
        // A formula that did not change keeps the exact text that its author wrote.
        return changed ? FormulaRenderer.toFormulaString(book, parts) : formula.text();
    }

    private Ptg cell(RefPtgBase cell, RowMap map, String turns, boolean widen) {
        if (!map.has(cell.getRow())) {
            return new RefErrorPtg();
        }
        String context = cell.isRowRelative() ? turns : RowMap.OUTSIDE;
        int first = map.start(cell.getRow(), context);
        int last = map.end(cell.getRow(), context);
        if (widen && last > first && cell instanceof Pxg pxg) {
            return new Area3DPxg(new SheetIdentifier(null, new NameIdentifier(pxg.getSheetName(), true)), new AreaReference(new CellReference(first, cell.getColumn(), true, true),
                    new CellReference(last, cell.getColumn(), true, true), workbook.getSpreadsheetVersion()));
        }
        cell.setRow(limited(first));
        return cell;
    }

    private static Ptg area(AreaPtgBase area, RowMap map, String turns) {
        if (area.getFirstRow() == 0 && area.getLastRow() >= LAST_ROW) {
            return area;
        }
        int first = map.start(area.getFirstRow(), area.isFirstRowRelative() ? turns : RowMap.OUTSIDE);
        int last = map.end(area.getLastRow(), area.isLastRowRelative() ? turns : RowMap.OUTSIDE);
        if (first > last) {
            return new AreaErrPtg();
        }
        area.setFirstRow(limited(first));
        area.setLastRow(limited(last));
        return area;
    }

    private static int limited(int row) {
        if (row > LAST_ROW) {
            throw new IllegalArgumentException("A sheet would have more rows than Excel allows");
        }
        return row;
    }

    /** Changes a list of ranges such as {@code A2:C5 E2}, as used by conditional formats. */
    String ranges(String sheet, String ranges) {
        RowMap map = maps.get(sheet);
        if (map == null) {
            return ranges;
        }
        StringBuilder changed = new StringBuilder();
        for (String range : ranges.strip().split("\\s+")) {
            Ptg moved = area(new AreaPtg(new AreaReference(range, workbook.getSpreadsheetVersion())), map, RowMap.OUTSIDE);
            if (moved instanceof AreaPtg area) {
                changed.append(changed.isEmpty() ? "" : " ").append(new CellReference(area.getFirstRow(), area.getFirstColumn()).formatAsString())
                        .append(':').append(new CellReference(area.getLastRow(), area.getLastColumn()).formatAsString());
            }
        }
        return changed.toString();
    }
}
