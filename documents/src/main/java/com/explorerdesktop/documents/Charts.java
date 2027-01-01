// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.documents.Formulas.Parsed;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFChart;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** Points the charts of a workbook at the rows that were written. A chart also holds a copy of its figures, which is written again. */
final class Charts {

    private static final String ROOT = "chartSpace";
    private final XSSFWorkbook book;
    private final Formulas formulas;
    /** By part name, then by the text of the reference. */
    private final Map<String, Map<String, Parsed>> references = new HashMap<>();

    Charts(XSSFWorkbook book, Formulas formulas) {
        this.book = book;
        this.formulas = formulas;
        for (int i = 0; i < book.getNumberOfSheets(); i++) {
            XSSFSheet sheet = book.getSheetAt(i);
            if (sheet.getDrawingPatriarch() != null) {
                sheet.getDrawingPatriarch().getCharts().forEach(chart -> read(chart, sheet.getSheetName()));
            }
        }
    }

    private void read(XSSFChart chart, String sheet) {
        PackagePart part = chart.getPackagePart();
        Map<String, Parsed> found = new HashMap<>();
        try (ByteArrayOutputStream xml = new ByteArrayOutputStream()) {
            part.getInputStream().transferTo(xml);
            for (Element formula : formulas(Xml.parse(xml.toByteArray()))) {
                found.put(formula.getTextContent(), formulas.read(formula.getTextContent(), FormulaType.NAMEDRANGE, -1, 0, sheet + ": chart"));
            }
        } catch (IOException e) {
            throw new IllegalArgumentException(sheet + ": a chart could not be read", e);
        }
        references.put(part.getPartName().getName().substring(1), found);
    }

    private static List<Element> formulas(Document chart) {
        return Xml.all(chart, prefix(chart.getDocumentElement()) + "f");
    }

    /** Excel names the elements of a chart {@code c:chart}, and other programs may leave out the first part. */
    private static String prefix(Element element) {
        String root = element.getOwnerDocument().getDocumentElement().getTagName();
        if (!root.endsWith(ROOT)) {
            throw new IllegalArgumentException("The file has a chart in an unknown format. Open it in Excel and save it again");
        }
        return root.substring(0, root.length() - ROOT.length());
    }

    /** Returns the parts of the file to replace. */
    Map<String, byte[]> update(OfficeFile file) {
        Map<String, byte[]> changed = new HashMap<>();
        references.forEach((name, found) -> {
            Document chart = Xml.parse(file.parts().get(name));
            for (Element formula : formulas(chart)) {
                String moved = formulas.adaptSeries(found.get(formula.getTextContent()));
                formula.setTextContent(moved);
                refresh((Element) formula.getParentNode(), moved);
            }
            changed.put(name, Xml.write(chart));
        });
        return changed;
    }

    private void refresh(Element reference, String formula) {
        String prefix = prefix(reference);
        for (Element cache : Xml.children(reference)) {
            boolean numbers = cache.getTagName().equals(prefix + "numCache");
            if (!cache.getTagName().endsWith("Cache")) {
                continue;
            }
            List<CellReference> cells = numbers || cache.getTagName().equals(prefix + "strCache") ? cells(formula) : List.of();
            if (cells.isEmpty()) {
                reference.removeChild(cache);
                continue;
            }
            Xml.children(cache).stream().filter(c -> !c.getTagName().equals(prefix + "formatCode")).forEach(cache::removeChild);
            add(cache, prefix + "ptCount").setAttribute("val", String.valueOf(cells.size()));
            for (int i = 0; i < cells.size(); i++) {
                String value = value(cells.get(i), numbers);
                if (value != null) {
                    Element point = add(cache, prefix + "pt");
                    point.setAttribute("idx", String.valueOf(i));
                    add(point, prefix + "v").setTextContent(value);
                }
            }
        }
    }

    private static Element add(Element parent, String name) {
        Element child = parent.getOwnerDocument().createElement(name);
        parent.appendChild(child);
        return child;
    }

    /** The cells of a plain reference, or none for anything else. */
    private List<CellReference> cells(String formula) {
        try {
            AreaReference area = new AreaReference(formula, book.getSpreadsheetVersion());
            return area.getFirstCell().getSheetName() == null ? List.of() : List.of(area.getAllReferencedCells());
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    private String value(CellReference at, boolean number) {
        XSSFSheet sheet = book.getSheet(at.getSheetName());
        XSSFRow row = sheet == null ? null : sheet.getRow(at.getRow());
        Cell cell = row == null ? null : row.getCell(at.getCol());
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (number) {
            return type == CellType.NUMERIC ? String.valueOf(cell.getNumericCellValue()) : null;
        }
        return switch (type) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> new DataFormatter(java.util.Locale.UK).formatRawCellContents(cell.getNumericCellValue(), cell.getCellStyle().getDataFormat(),
                    cell.getCellStyle().getDataFormatString());
            default -> null;
        };
    }
}
