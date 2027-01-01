// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.InputType;
import com.explorerdesktop.engine.model.InputSpec.TableColumn;
import com.explorerdesktop.engine.model.TableValue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xssf.usermodel.XSSFChart;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;

/** A template with everything that a tool offers, for someone to rearrange and format in Word or Excel. */
public final class StarterTemplate {

    private static final int TITLE_SIZE = 18;
    private static final int HEADING_SIZE = 13;
    /** Wider tables do not fit on a page. */
    private static final int MAX_WORD_COLUMNS = 8;
    private static final int MAX_SHEET_NAME = 31;
    private static final int COLUMN_WIDTH = 18 * 256;
    private static final int CHART_WIDTH = 8;
    private static final int CHART_HEIGHT = 16;
    private static final String VALUE = "{{ %s }}";
    private static final String NUMBER = "#,##0.00";

    /** A name that stands for rows. */
    private record Table(String name, List<Column> columns) {

        String cell(int index, boolean formatted) {
            Column column = columns.get(index);
            String field = "row" + (column.name().matches("[A-Za-z_]\\w*") ? "." + column.name() : "['" + column.name().replace("'", "\\'") + "']");
            return (index == 0 ? "{%% for row in %s %%}".formatted(name) : "") + VALUE.formatted(formatted && isDecimal(column) ? field + " | format: '" + NUMBER + "'" : field);
        }
    }

    private StarterTemplate() {
    }

    /**
     * Makes a template.
     *
     * @param inputs what the user chooses
     * @param steps the columns of each step that the document can read
     */
    public static byte[] make(DocumentFormat format, String title, List<InputSpec> inputs, Map<String, List<Column>> steps) {
        Map<String, String> values = new LinkedHashMap<>();
        if (format == DocumentFormat.PDF) {
            throw new IllegalArgumentException("A PDF is designed in the application, and has no starter file");
        }
        List<Table> tables = new ArrayList<>();
        for (InputSpec input : inputs) {
            if (input.type() == InputType.TABLE) {
                List<Column> columns = new ArrayList<>(List.of(Column.of(TableValue.KEY, ColumnType.STRING)));
                input.columns().stream().map(StarterTemplate::column).forEach(columns::add);
                tables.add(new Table(input.name(), columns));
            } else {
                values.put(input.label() == null || input.label().isBlank() ? input.name() : input.label(), VALUE.formatted(input.name()));
            }
        }
        steps.forEach((name, columns) -> tables.add(new Table(name, columns)));
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (format == DocumentFormat.WORD) {
                word(title, values, tables, out);
            } else {
                excel(title, values, tables, out);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Column column(TableColumn column) {
        return Column.of(column.name(), column.type() == InputType.DECIMAL ? ColumnType.DOUBLE : ColumnType.STRING);
    }

    private static boolean isDecimal(Column column) {
        return column.type() == ColumnType.DOUBLE || column.type() == ColumnType.DECIMAL;
    }

    private static void word(String title, Map<String, String> values, List<Table> tables, ByteArrayOutputStream out) throws IOException {
        try (XWPFDocument document = new XWPFDocument()) {
            heading(document, title, TITLE_SIZE);
            values.forEach((label, tag) -> {
                XWPFParagraph line = document.createParagraph();
                XWPFRun name = line.createRun();
                name.setBold(true);
                name.setText(label + ": ");
                line.createRun().setText(tag);
            });
            for (Table table : tables) {
                heading(document, table.name(), HEADING_SIZE);
                int columns = Math.min(MAX_WORD_COLUMNS, table.columns().size());
                XWPFTable shown = document.createTable(2, columns);
                shown.setWidth("100%");
                for (int i = 0; i < columns; i++) {
                    XWPFRun name = shown.getRow(0).getCell(i).getParagraphs().getFirst().createRun();
                    name.setBold(true);
                    name.setText(table.columns().get(i).name());
                    shown.getRow(1).getCell(i).setText(table.cell(i, true) + (i == columns - 1 ? "{% endfor %}" : ""));
                }
                document.createParagraph();
            }
            document.write(out);
        }
    }

    private static void heading(XWPFDocument document, String text, int size) {
        XWPFRun run = document.createParagraph().createRun();
        run.setBold(true);
        run.setFontSize(size);
        run.setText(text);
    }

    private static void excel(String title, Map<String, String> values, List<Table> tables, ByteArrayOutputStream out) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            CellStyle large = bold(book, TITLE_SIZE);
            CellStyle strong = bold(book, XSSFFont.DEFAULT_FONT_SIZE);
            CellStyle number = book.createCellStyle();
            number.setDataFormat(book.createDataFormat().getFormat(NUMBER));
            XSSFSheet first = book.createSheet("Report");
            text(first.createRow(0), 0, title, large);
            int next = 2;
            for (Map.Entry<String, String> value : values.entrySet()) {
                XSSFRow row = first.createRow(next++);
                text(row, 0, value.getKey(), strong);
                text(row, 1, value.getValue(), null);
            }
            first.setColumnWidth(0, COLUMN_WIDTH);
            first.setColumnWidth(1, COLUMN_WIDTH);
            for (Table table : tables) {
                XSSFSheet sheet = book.createSheet(sheetName(book, table.name()));
                sheet.createRow(0);
                sheet.createRow(1);
                sheet.createFreezePane(0, 1);
                int columns = table.columns().size();
                for (int i = 0; i < columns; i++) {
                    text(sheet.getRow(0), i, table.columns().get(i).name(), strong);
                    text(sheet.getRow(1), i, table.cell(i, false) + (i == columns - 1 ? "{% endfor %}" : ""), isDecimal(table.columns().get(i)) ? number : null);
                    sheet.setColumnWidth(i, COLUMN_WIDTH);
                }
                chart(sheet, table);
            }
            book.write(out);
        }
    }

    /** Excel allows 31 characters, and takes capitals and small letters for the same. */
    private static String sheetName(XSSFWorkbook book, String wanted) {
        String name = wanted;
        for (int i = 2; name.length() > MAX_SHEET_NAME || book.getSheet(name) != null; i++) {
            name = wanted.substring(0, Math.min(wanted.length(), MAX_SHEET_NAME - 3)) + "_" + i;
        }
        return name;
    }

    /** Shows the first column with numbers by the first one with words, as an example of a chart that follows its rows. */
    private static void chart(XSSFSheet sheet, Table table) {
        Optional<Column> words = table.columns().stream().filter(c -> c.type() == ColumnType.STRING).findFirst();
        Optional<Column> amounts = table.columns().stream().filter(StarterTemplate::isDecimal).findFirst();
        if (words.isEmpty() || amounts.isEmpty()) {
            return;
        }
        int word = table.columns().indexOf(words.get());
        int amount = table.columns().indexOf(amounts.get());
        int left = table.columns().size() + 1;
        XSSFDrawing drawing = sheet.createDrawingPatriarch();
        XSSFChart chart = drawing.createChart(drawing.createAnchor(0, 0, 0, 0, left, 0, left + CHART_WIDTH, CHART_HEIGHT));
        XDDFChartData data = chart.createData(ChartTypes.BAR, chart.createCategoryAxis(AxisPosition.BOTTOM), chart.createValueAxis(AxisPosition.LEFT));
        data.addSeries(XDDFDataSourcesFactory.fromStringCellRange(sheet, new CellRangeAddress(1, 1, word, word)),
                XDDFDataSourcesFactory.fromNumericCellRange(sheet, new CellRangeAddress(1, 1, amount, amount)))
                .setTitle(amounts.get().name(), new CellReference(sheet.getSheetName(), 0, amount, true, true));
        chart.plot(data);
    }

    private static CellStyle bold(XSSFWorkbook book, int size) {
        XSSFFont font = book.createFont();
        font.setBold(true);
        font.setFontHeightInPoints((short) size);
        CellStyle style = book.createCellStyle();
        style.setFont(font);
        return style;
    }

    private static void text(XSSFRow row, int column, String text, CellStyle style) {
        row.createCell(column).setCellValue(text);
        if (style != null) {
            row.getCell(column).setCellStyle(style);
        }
    }
}
