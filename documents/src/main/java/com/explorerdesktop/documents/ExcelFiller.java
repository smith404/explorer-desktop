// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.documents.Formulas.Parsed;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Name;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.drawingml.x2006.spreadsheetDrawing.CTMarker;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCfRule;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTConditionalFormatting;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDataValidation;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;

/** Fills in one copy of a workbook, and moves everything that refers to rows along with them. */
final class ExcelFiller {

    /** Working out formulas stops after this. Excel does the rest when the document is opened. */
    private static final long MAX_CALCULATION = 20_000_000_000L;
    private final XSSFWorkbook book;
    private final Formulas formulas;
    private final Map<String, PlacedTemplate> templates;
    /** Formulas of the sheets that have no tags. */
    private final Map<XSSFCell, Parsed> elsewhere = new LinkedHashMap<>();
    private final Map<String, SheetWriter> writers = new HashMap<>();
    private final Map<Name, Parsed> names = new HashMap<>();
    private final Charts charts;

    /** Reads every formula while the rows are still where the template has them. */
    ExcelFiller(XSSFWorkbook book, Map<String, PlacedTemplate> templates) {
        this.book = book;
        this.templates = templates;
        this.formulas = new Formulas(book);
        for (int i = 0; i < book.getNumberOfSheets(); i++) {
            XSSFSheet sheet = book.getSheetAt(i);
            if (templates.containsKey(sheet.getSheetName())) {
                requireNoSparklines(sheet);
                writers.put(sheet.getSheetName(), new SheetWriter(sheet, formulas));
                changeRules(sheet, rule -> rule(rule, sheet).text());
            } else {
                sheet.forEach(row -> row.forEach(cell -> {
                    if (cell.getCellType() == CellType.FORMULA) {
                        elsewhere.put((XSSFCell) cell, SheetWriter.formula((XSSFCell) cell, formulas));
                    }
                }));
            }
        }
        for (Name name : book.getAllNames()) {
            if (!name.isFunctionName() && !name.getRefersToFormula().isBlank()) {
                names.put(name, formulas.read(name.getRefersToFormula(), FormulaType.NAMEDRANGE, name.getSheetIndex(), 0, "Name " + name.getNameName()));
            }
        }
        this.charts = new Charts(book, formulas);
    }

    private static void requireNoSparklines(XSSFSheet sheet) {
        CTWorksheet worksheet = sheet.getCTWorksheet();
        if (worksheet.isSetExtLst() && worksheet.getExtLst().xmlText().contains("sparkline")) {
            throw new IllegalArgumentException(sheet.getSheetName() + ": sparklines cannot be updated when rows are added. Use a chart");
        }
    }

    void fill(Map<String, Object> values, OutputStream out) throws IOException {
        writers.forEach((name, writer) -> {
            templates.get(name).render(values, writer);
            formulas.moved(name, writer.finish());
        });
        List<XSSFCell> calculated = new ArrayList<>();
        elsewhere.forEach((cell, formula) -> {
            cell.setCellFormula(formulas.adapt(formula, RowMap.OUTSIDE));
            calculated.add(cell);
        });
        // Those outside loops first: they are the totals.
        writers.values().forEach(writer -> writer.writeFormulas(formulas, calculated));
        names.forEach((name, formula) -> name.setRefersToFormula(formulas.adapt(formula, RowMap.OUTSIDE)));
        writers.values().forEach(writer -> moveParts(writer.sheet(), writer.map()));
        calculate(calculated);
        book.setForceFormulaRecalculation(true);
        ByteArrayOutputStream filled = new ByteArrayOutputStream();
        book.write(filled);
        OfficeFile file = OfficeFile.reopen(filled.toByteArray());
        file.write(charts.update(file), out);
    }

    /** Viewers, and Excel until someone allows editing, show the stored result of a formula. */
    private void calculate(List<XSSFCell> cells) {
        XSSFFormulaEvaluator evaluator = book.getCreationHelper().createFormulaEvaluator();
        long start = System.nanoTime();
        for (XSSFCell cell : cells) {
            boolean done = false;
            if (System.nanoTime() - start < MAX_CALCULATION) {
                try {
                    evaluator.evaluateFormulaCell(cell);
                    done = true;
                } catch (RuntimeException e) {
                    // A function that only Excel knows. An old result would be wrong, so it is left empty.
                    done = false;
                }
            }
            if (!done && cell.getCTCell().isSetV()) {
                cell.getCTCell().unsetV();
            }
        }
    }

    private void moveParts(XSSFSheet sheet, RowMap map) {
        String name = sheet.getSheetName();
        for (XSSFTable table : sheet.getTables()) {
            String area = formulas.ranges(name, table.getCTTable().getRef());
            table.getCTTable().setRef(area);
            if (table.getCTTable().isSetAutoFilter()) {
                table.getCTTable().getAutoFilter().setRef(formulas.ranges(name, table.getCTTable().getAutoFilter().getRef()));
            }
            table.updateReferences();
        }
        CTWorksheet worksheet = sheet.getCTWorksheet();
        if (worksheet.isSetAutoFilter()) {
            worksheet.getAutoFilter().setRef(formulas.ranges(name, worksheet.getAutoFilter().getRef()));
        }
        for (CTConditionalFormatting format : worksheet.getConditionalFormattingArray()) {
            format.setSqref(List.of(formulas.ranges(name, joined(format.getSqref())).split(" ")));
        }
        for (CTDataValidation check : checks(worksheet)) {
            check.setSqref(List.of(formulas.ranges(name, joined(check.getSqref())).split(" ")));
        }
        changeRules(sheet, rule -> formulas.adapt(rule(rule, sheet), RowMap.OUTSIDE));
        if (sheet.getDrawingPatriarch() != null) {
            sheet.getDrawingPatriarch().getCTDrawing().getTwoCellAnchorList().forEach(a -> move(a.getFrom(), a.getTo(), map));
            sheet.getDrawingPatriarch().getCTDrawing().getOneCellAnchorList().forEach(a -> move(a.getFrom(), null, map));
        }
    }

    /** Conditional formats and checks of what someone types. */
    private static void changeRules(XSSFSheet sheet, UnaryOperator<String> change) {
        for (CTConditionalFormatting format : sheet.getCTWorksheet().getConditionalFormattingArray()) {
            for (CTCfRule rule : format.getCfRuleArray()) {
                for (int i = 0; i < rule.sizeOfFormulaArray(); i++) {
                    rule.setFormulaArray(i, change.apply(rule.getFormulaArray(i)));
                }
            }
        }
        for (CTDataValidation check : checks(sheet.getCTWorksheet())) {
            if (check.isSetFormula1()) {
                check.setFormula1(change.apply(check.getFormula1()));
            }
            if (check.isSetFormula2()) {
                check.setFormula2(change.apply(check.getFormula2()));
            }
        }
    }

    private static List<CTDataValidation> checks(CTWorksheet worksheet) {
        return worksheet.isSetDataValidations() ? List.of(worksheet.getDataValidations().getDataValidationArray()) : List.of();
    }

    private Parsed rule(String formula, XSSFSheet sheet) {
        return formulas.read(formula, FormulaType.CELL, book.getSheetIndex(sheet), 0, sheet.getSheetName() + ", conditional format or data validation");
    }

    private static String joined(List<?> ranges) {
        StringBuilder all = new StringBuilder();
        ranges.forEach(range -> all.append(all.isEmpty() ? "" : " ").append(range));
        return all.toString();
    }

    /** Pictures and charts keep their size. */
    private static void move(CTMarker from, CTMarker to, RowMap map) {
        int moved = map.start(from.getRow(), RowMap.OUTSIDE) - from.getRow();
        from.setRow(from.getRow() + moved);
        if (to != null) {
            to.setRow(to.getRow() + moved);
        }
    }

    static String placeOf(XSSFCell cell) {
        return cell.getSheet().getSheetName() + "!" + new CellReference(cell).formatAsString(false);
    }
}
