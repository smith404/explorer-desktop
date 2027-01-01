// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFChart;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExcelTemplateTest {

    private static final Map<String, Object> VALUES = values();

    private static Map<String, Object> values() {
        Map<String, Object> values = new HashMap<>(WordTemplateTest.VALUES);
        values.put("regions", WordTemplateTest.table(List.of("region"), List.of("EU"), List.of("AS")));
        values.put("time", LocalDateTime.of(2026, 1, 31, 14, 30));
        values.put("reference", 1234567890123456789L);
        values.put("long", "x".repeat(40_000));
        return values;
    }

    /** Rows separated by new lines, cells by bars. A cell that starts with an equals sign is a formula, and one with a hash a number. */
    private static void write(XSSFSheet sheet, String text) {
        String[] rows = text.split("\n");
        for (int r = 0; r < rows.length; r++) {
            String[] cells = rows[r].split("\\|(?![^{}]*}})");
            for (int c = 0; c < cells.length; c++) {
                String cell = cells[c].strip();
                XSSFCell to = (sheet.getRow(r) == null ? sheet.createRow(r) : sheet.getRow(r)).createCell(c);
                if (cell.startsWith("=")) {
                    to.setCellFormula(cell.substring(1));
                } else if (cell.startsWith("#")) {
                    to.setCellValue(Double.parseDouble(cell.substring(1)));
                } else if (!cell.isEmpty()) {
                    to.setCellValue(cell);
                }
            }
        }
    }

    private static byte[] workbook(String text, Consumer<XSSFSheet> more) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            XSSFSheet sheet = book.createSheet("Report");
            write(sheet, text);
            more.accept(sheet);
            return bytes(book);
        }
    }

    private static byte[] bytes(XSSFWorkbook book) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        book.write(out);
        return out.toByteArray();
    }

    private static byte[] fillBytes(byte[] template) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeTemplate.read(template).fill(VALUES, out);
        return out.toByteArray();
    }

    private static XSSFSheet fill(byte[] template) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(fillBytes(template))).getSheetAt(0);
    }

    private static XSSFSheet fill(String text) throws IOException {
        return fill(workbook(text, sheet -> { }));
    }

    /** A formula is shown with its result. */
    private static String text(XSSFSheet sheet) {
        StringBuilder text = new StringBuilder();
        sheet.forEach(row -> {
            row.forEach(cell -> text.append(switch (cell.getCellType()) {
                case FORMULA -> "=" + cell.getCellFormula() + "→" + result((XSSFCell) cell);
                case NUMERIC -> BigDecimal.valueOf(cell.getNumericCellValue()).toPlainString();
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                default -> cell.getStringCellValue();
            }).append('|'));
            text.append('\n');
        });
        return text.toString();
    }

    private static String result(XSSFCell cell) {
        return switch (cell.getCachedFormulaResultType()) {
            case NUMERIC -> BigDecimal.valueOf(cell.getNumericCellValue()).toPlainString();
            case ERROR -> cell.getErrorCellString();
            default -> cell.getStringCellValue();
        };
    }

    @Test
    void writesTypedValues() throws IOException {
        XSSFSheet sheet = fill("{{ day }}|{{ time }}|{{ urgent }}|{{ totals.exposure }}|{{ countries }}|On {{ day }}: {{ totals.exposure | format: '#,##0' }}|{{ reference }}|{{ note }}");
        assertThat(sheet.getRow(0).getCell(0).getLocalDateTimeCellValue()).isEqualTo(LocalDate.of(2026, 1, 31).atStartOfDay());
        assertThat(sheet.getRow(0).getCell(0).getCellStyle().getDataFormatString()).isEqualTo("d mmm yyyy");
        assertThat(sheet.getRow(0).getCell(1).getLocalDateTimeCellValue()).isEqualTo(LocalDateTime.of(2026, 1, 31, 14, 30));
        assertThat(text(sheet)).endsWith("true|1234591.391|France, Italy|On 31 Jan 2026: 1,234,591|1234567890123456789||\n");
    }

    @Test
    void neverTurnsDataIntoAFormula() throws IOException {
        XSSFSheet sheet = fill("{% for h in holdings %}{{ h.name }}{% endfor %}");
        assertThat(sheet.getRow(0).getCell(0).getCellType()).isEqualTo(CellType.STRING);
        assertThat(fill("{% for h in holdings %}|{{ h.name }}|{% endfor %}").getRow(2).getCell(1).getCellType()).isEqualTo(CellType.STRING);
    }

    @Test
    void keepsTheFormatOfACell() throws IOException {
        XSSFSheet sheet = fill(workbook("{% for h in holdings %}{{ h.name }}|{{ h.exposure }}{% endfor %}|{{ day }}", s -> {
            XSSFCellStyle style = s.getWorkbook().createCellStyle();
            s.getWorkbook().createFont().setBold(true);
            style.setDataFormat(s.getWorkbook().createDataFormat().getFormat("#,##0.00"));
            s.getRow(0).getCell(1).setCellStyle(style);
            XSSFCellStyle year = s.getWorkbook().createCellStyle();
            year.setDataFormat(s.getWorkbook().createDataFormat().getFormat("yyyy"));
            s.getRow(0).getCell(2).setCellStyle(year);
            s.getRow(0).setHeightInPoints(33);
            XSSFRichTextString words = new XSSFRichTextString("Not bold, bold");
            words.applyFont(10, 14, (short) 1);
            s.getRow(0).createCell(3).setCellValue(words);
        }));
        assertThat(sheet.getRow(2).getCell(3).getRichStringCellValue().numFormattingRuns()).isEqualTo(2);
        assertThat(sheet.getRow(2).getCell(1).getCellStyle().getDataFormatString()).isEqualTo("#,##0.00");
        assertThat(sheet.getRow(2).getCell(2).getCellStyle().getDataFormatString()).isEqualTo("yyyy");
        assertThat(sheet.getRow(2).getHeightInPoints()).isEqualTo(33);
    }

    @Test
    void movesFormulasWithTheirRows() throws IOException {
        assertThat(text(fill("""
                Name|Exposure|Share|Total
                {% for h in holdings %}{{ h.name }}|{{ h.exposure }}|=B2/$B$3|=SUM(B$2:B2){% endfor %}
                Total|=SUM(B2:B2)|=B3*2|=IF(B3>0,"Big","Small")
                """.replace("=SUM(B$2:B2){% endfor %}", "=SUM(B$2:B2)|{% endfor %}")))).isEqualTo("""
                Name|Exposure|Share|Total|
                Alpha & Sons|1234567.891|=B2/$B$5→0.9999809653621665|=SUM(B$2:B2)→1234567.891||
                Beta <Ltd>|20.5|=B3/$B$5→0.000016604684067491606|=SUM(B$2:B3)→1234588.391||
                =1+1|3.0|=B4/$B$5→0.0000024299537659743813|=SUM(B$2:B4)→1234591.391||
                Total|=SUM(B2:B4)→1234591.391|=B5*2→2469182.782|=IF(B5>0,"Big","Small")→Big|
                """);
    }

    @Test
    void repeatsBlocksInsideBlocks() throws IOException {
        assertThat(text(fill("""
                {% for r in regions %}
                Region|{{ r.region }}
                {% for h in holdings %}{% if h.region == r.region %}
                {{ h.name }}|{{ h.exposure }}
                {% endif %}{% endfor %}
                Subtotal|=SUM(B4:B4)
                {% endfor %}
                All|=SUM(B2:B6)/2
                """))).isEqualTo("""
                Region|EU|
                Alpha & Sons|1234567.891|
                =1+1|3.0|
                Subtotal|=SUM(B2:B3)→1234570.891|
                Region|AS|
                Beta <Ltd>|20.5|
                Subtotal|=SUM(B6:B6)→20.5|
                All|=SUM(B1:B7)/2→1234591.391|
                """);
    }

    @Test
    void keepsAnEmptyRowWhenThereAreNoResults() throws IOException {
        assertThat(text(fill("Name|Exposure\n{% for h in empty %}{{ h.name }}|{{ h.exposure }}|{% endfor %}\nTotal|=SUM(B2:B2)")))
                .isEqualTo("Name|Exposure|\n|||\nTotal|=SUM(B2:B2)→0.0|\n");
        assertThat(text(fill("Yes{% if none %}\nHidden|#5\n{% endif %}\nNext|=B2".replace("Yes{% if none %}", "{% if none %}")))).isEqualTo("Next|=#REF!→#REF!|\n");
    }

    @Test
    void movesEverythingElseThatRefersToRows() throws IOException {
        byte[] template = workbook("Name|Exposure\n{% for h in holdings %}{{ h.name }}|{{ h.exposure }}|{% endfor %}\nMerged||\nTotal", sheet -> {
            sheet.addMergedRegion(new CellRangeAddress(2, 2, 0, 1));
            XSSFTable table = sheet.createTable(new AreaReference("A1:B2", sheet.getWorkbook().getSpreadsheetVersion()));
            table.setName("Holdings");
            table.setDisplayName("Holdings");
            table.getCTTable().addNewAutoFilter().setRef("A1:B2");
            var name = sheet.getWorkbook().createName();
            name.setNameName("Amounts");
            name.setRefersToFormula("Report!$B$2:$B$2");
            sheet.getRow(3).createCell(1).setCellFormula("SUM(Holdings[Exposure])");
            sheet.getRow(3).createCell(2).setCellFormula("SUM(Amounts)");
            var formats = sheet.getSheetConditionalFormatting();
            formats.addConditionalFormatting(new CellRangeAddress[] {CellRangeAddress.valueOf("B2:B2")}, formats.createConditionalFormattingRule("B2>$B$4"));
            DataValidationHelper checks = sheet.getDataValidationHelper();
            sheet.addValidationData(checks.createValidation(checks.createExplicitListConstraint(new String[] {"a"}), new CellRangeAddressList(1, 1, 0, 0)));
            sheet.addValidationData(checks.createValidation(checks.createFormulaListConstraint("$A$2:$A$2"), new CellRangeAddressList(4, 4, 0, 0)));
            XSSFSheet other = sheet.getWorkbook().createSheet("Other");
            other.createRow(0).createCell(0).setCellFormula("Report!B4+COUNTA(Report!A:A)");
        });
        XSSFSheet sheet = fill(template);
        assertThat(sheet.getMergedRegions()).extracting(CellRangeAddress::formatAsString).containsExactly("A5:B5");
        assertThat(sheet.getTables().getFirst().getCTTable().getRef()).isEqualTo("A1:B4");
        assertThat(sheet.getTables().getFirst().getCTTable().getAutoFilter().getRef()).isEqualTo("A1:B4");
        assertThat(sheet.getWorkbook().getName("Amounts").getRefersToFormula()).isEqualTo("Report!$B$2:$B$4");
        var format = sheet.getSheetConditionalFormatting().getConditionalFormattingAt(0);
        assertThat(format.getFormattingRanges()[0].formatAsString()).isEqualTo("B2:B4");
        assertThat(format.getRule(0).getFormula1()).isEqualTo("B2>$B$6");
        assertThat(sheet.getDataValidations().getFirst().getRegions().getCellRangeAddresses()[0].formatAsString()).isEqualTo("A2:A4");
        assertThat(sheet.getDataValidations().getLast().getValidationConstraint().getFormula1()).isEqualTo("$A$2:$A$4");
        assertThat(sheet.getDataValidations().getLast().getRegions().getCellRangeAddresses()[0].formatAsString()).isEqualTo("A7");
        assertThat(sheet.getRow(5).getCell(1).getNumericCellValue()).isEqualTo(1234591.391);
        assertThat(sheet.getRow(5).getCell(2).getNumericCellValue()).isEqualTo(1234591.391);
        assertThat(sheet.getWorkbook().getSheet("Other").getRow(0).getCell(0).getCellFormula()).isEqualTo("Report!B6+COUNTA(Report!A:A)");
        assertThat(sheet.getWorkbook().getSheet("Other").getRow(0).getCell(0).getNumericCellValue()).isEqualTo(1234591.391 + 6);
    }

    static void addChart(XSSFSheet sheet, String names, String amounts) {
        var drawing = sheet.createDrawingPatriarch();
        XSSFChart chart = drawing.createChart(drawing.createAnchor(0, 0, 0, 0, 0, 5, 6, 20));
        var category = chart.createCategoryAxis(AxisPosition.BOTTOM);
        var amount = chart.createValueAxis(AxisPosition.LEFT);
        XDDFChartData data = chart.createData(ChartTypes.BAR, category, amount);
        data.addSeries(XDDFDataSourcesFactory.fromStringCellRange(sheet, CellRangeAddress.valueOf(names)),
                XDDFDataSourcesFactory.fromNumericCellRange(sheet, CellRangeAddress.valueOf(amounts))).setTitle("Exposure", new CellReference("Report!$B$1"));
        chart.plot(data);
    }

    @Test
    void chartsShowTheNewRows() throws IOException {
        byte[] template = workbook("Name|Exposure\n{% for h in holdings %}{{ h.name }}|{{ h.exposure }}|{% endfor %}\nTotal|=SUM(B2:B2)", sheet -> addChart(sheet, "A2:A2", "B2:B2"));
        byte[] filled = fillBytes(template);
        String chart = new String(OfficeFile.reopen(filled).parts().get("xl/charts/chart1.xml"), StandardCharsets.UTF_8);
        assertThat(chart).contains("<c:f>Report!$A$2:$A$4</c:f>").contains("<c:f>Report!$B$2:$B$4</c:f>").contains("<c:f>Report!$B$1</c:f>")
                .contains("<c:pt idx=\"0\"><c:v>Alpha &amp; Sons</c:v></c:pt>").contains("<c:ptCount val=\"3\"/><c:pt idx=\"0\"><c:v>1234567.891</c:v></c:pt>")
                .contains("<c:pt idx=\"2\"><c:v>3.0</c:v></c:pt>").doesNotContain("{");
        OfficeFile other = OfficeFile.read(template);
        String plain = new String(other.parts().get("xl/charts/chart1.xml"), StandardCharsets.UTF_8).replace("xmlns:c=", "xmlns=").replace("<c:", "<").replace("</c:", "</");
        ByteArrayOutputStream without = new ByteArrayOutputStream();
        other.write(Map.of("xl/charts/chart1.xml", plain.getBytes(StandardCharsets.UTF_8)), without);
        assertThat(new String(OfficeFile.reopen(fillBytes(without.toByteArray())).parts().get("xl/charts/chart1.xml"), StandardCharsets.UTF_8))
                .contains("<f>Report!$B$2:$B$4</f>").contains("<pt idx=\"2\"><v>3.0</v></pt>");
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(filled))) {
            // It started below row 5, which is now two rows further down, and keeps its size.
            var anchor = book.getSheetAt(0).getDrawingPatriarch().getCTDrawing().getTwoCellAnchorArray(0);
            assertThat(anchor.getFrom().getRow()).isEqualTo(7);
            assertThat(anchor.getTo().getRow()).isEqualTo(22);
        }
    }

    @Test
    void listsWhatItReadsAndWhere() throws IOException {
        OfficeTemplate template = OfficeTemplate.read(workbook("x|{{ day }}\n{% for h in holdings %}{{ h.name }}|{% endfor %}", s -> { }));
        assertThat(template.format()).isEqualTo(DocumentFormat.EXCEL);
        assertThat(template.fields()).extracting(f -> f.use().name() + f.use().parts() + " " + f.place())
                .containsExactly("day[] Report!B1", "holdings[] Report!A2", "holdings[name] Report!A2");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '~', quoteCharacter = '`', textBlock = """
            x|{{ day ~ Report!B1: '{{' is never closed
            {% for h in holdings %} ~ Report!A1: 'for' is never closed
            {{ day | column }} ~ Report!A1: there is no filter 'column' here
            {{ day }}|=WEBSERVICE("http://x") ~ Report!B1: the formula uses a function that reaches outside the workbook
            """)
    void explainsWrongTemplates(String text, String message) throws IOException {
        byte[] template = workbook(text, s -> { });
        assertThatThrownBy(() -> OfficeTemplate.read(template)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
    }

    @Test
    void explainsWhatCannotBeFilled() throws IOException {
        byte[] array = workbook("{{ day }}|#1", s -> s.setArrayFormula("SUM(B1:B1*2)", CellRangeAddress.valueOf("C1:C1")));
        assertThatThrownBy(() -> OfficeTemplate.read(array)).hasMessageContaining("Report!C1: array formulas");
        byte[] tall = workbook("{{ day }}", s -> s.createRow(6000).createCell(0).setCellValue("x"));
        assertThatThrownBy(() -> OfficeTemplate.read(tall)).hasMessageContaining("at most 5,000 rows");
        byte[] text = workbook("{{ long }}", s -> { });
        assertThatThrownBy(() -> fill(text)).hasMessageContaining("Report!A1 has text that is longer than the 32,767");
        byte[] damaged = WordTemplateTest.zip(Map.of("[Content_Types].xml", "<Types/>", "xl/workbook.xml", "<workbook/>"));
        assertThatThrownBy(() -> OfficeTemplate.read(damaged)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("save it as an Excel workbook");
    }
}
