// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.InputSpec.TableColumn;
import com.explorerdesktop.engine.model.InputType;
import com.explorerdesktop.engine.query.QueryTable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

class StarterTemplateTest {

    private static final List<Column> COLUMNS = List.of(Column.of("name", ColumnType.STRING), Column.of("Total, £", ColumnType.DECIMAL));
    private static final List<InputSpec> INPUTS = List.of(
            new InputSpec("day", "Close of business", null, InputType.DATE, true, false, null, null, null, null, null, null, null),
            new InputSpec("notches", null, null, InputType.TABLE, false, false, null, null, null, null, null, "codes",
                    List.of(new TableColumn("notch", null, InputType.INTEGER, null, null, null))));
    private static final Map<String, Object> VALUES = Map.of("day", LocalDate.of(2026, 1, 31),
            "notches", QueryTable.of(List.of(Column.of("key", ColumnType.STRING), Column.of("notch", ColumnType.LONG)), List.of(Map.of("key", "IT", "notch", 2L))),
            "totals", QueryTable.of(COLUMNS, List.of(Map.of("name", "North", "Total, £", new BigDecimal("1234.5")), Map.of("name", "South", "Total, £", new BigDecimal("1")))));

    private static ByteArrayInputStream fill(DocumentFormat format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeTemplate template = OfficeTemplate.read(StarterTemplate.make(format, "Exposure", INPUTS, Map.of("totals", COLUMNS)));
        assertThat(template.format()).isEqualTo(format);
        assertThat(template.fields()).extracting(f -> f.use().name()).contains("day", "notches", "totals");
        template.fill(VALUES, out);
        return new ByteArrayInputStream(out.toByteArray());
    }

    @Test
    void wordShowsEverythingTheToolOffers() throws IOException {
        try (XWPFDocument document = new XWPFDocument(fill(DocumentFormat.WORD))) {
            assertThat(document.getParagraphs().getFirst().getText()).isEqualTo("Exposure");
            assertThat(document.getParagraphs().get(1).getText()).isEqualTo("Close of business: 31 Jan 2026");
            assertThat(document.getTables().getFirst().getText()).isEqualTo("key\tnotch\nIT\t2\n");
            assertThat(document.getTables().get(1).getText()).isEqualTo("name\tTotal, £\nNorth\t1,234.50\nSouth\t1.00\n");
        }
    }

    @Test
    void sheetsGetNamesThatExcelAllows() throws IOException {
        byte[] made = StarterTemplate.make(DocumentFormat.EXCEL, "T", List.of(), new java.util.TreeMap<>(Map.of("report", COLUMNS, "a".repeat(40), COLUMNS, "a".repeat(39), COLUMNS)));
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(made))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(4);
            assertThat(book.getSheetAt(3).getSheetName()).isEqualTo("report_2");
            assertThat(book.getSheetAt(1).getSheetName()).isEqualTo("a".repeat(28) + "_2");
        }
    }

    @Test
    void excelHasASheetWithAChartForEachStep() throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook(fill(DocumentFormat.EXCEL))) {
            assertThat(book.getSheet("Report").getRow(2).getCell(1).getLocalDateTimeCellValue()).isEqualTo("2026-01-31T00:00");
            assertThat(book.getSheet("totals").getRow(2).getCell(1).getNumericCellValue()).isEqualTo(1);
            assertThat(book.getSheet("totals").getDrawingPatriarch().getCharts().getFirst().getCTChart().xmlText()).contains("totals!$B$2:$B$3");
            assertThat(book.getSheet("notches").getDrawingPatriarch()).isNull();
        }
    }
}
