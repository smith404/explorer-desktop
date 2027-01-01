// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.engine.model.PdfLayout;
import com.explorerdesktop.engine.model.PdfLayout.Block;
import com.explorerdesktop.engine.model.PdfLayout.BlockType;
import com.explorerdesktop.engine.model.PdfLayout.Chart;
import com.explorerdesktop.engine.model.PdfLayout.ChartKind;
import com.explorerdesktop.engine.model.PdfLayout.Figure;
import com.explorerdesktop.engine.model.PdfLayout.Paper;
import com.explorerdesktop.engine.query.QueryTable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PdfDocumentTest {

    private static final List<String> INDUSTRIES = List.of("Banking", "Energy", "Property", "Transport", "Retail", "Technology");

    private static QueryTable holdings(int rows) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("industry", INDUSTRIES.get(i % 6));
            row.put("holder", i == 1 ? "Οργανισμός Привет Łódź, with a long name that needs more than one line in its column" : "Holder " + i);
            row.put("exposure", 60_043_600.5 - i * 1_000_000 % 50_000_000);
            row.put("change", i == 2 ? null : (i % 2 == 0 ? 1 : -1) * 2_500_000.0 * (i % 6 + 1));
            row.put("traded", LocalDate.of(2026, 1, 1).plusDays(i % 300));
            all.add(row);
        }
        return QueryTable.of(List.of(Column.of("industry", ColumnType.STRING), Column.of("holder", ColumnType.STRING), Column.of("exposure", ColumnType.DOUBLE),
                Column.of("change", ColumnType.DOUBLE), Column.of("traded", ColumnType.DATE)), all);
    }

    private static Map<String, Object> values(int rows) {
        Map<String, Object> values = new HashMap<>();
        values.put("day", LocalDate.of(2026, 12, 30));
        values.put("holdings", holdings(rows));
        values.put("none", holdings(0));
        return values;
    }

    private static Block text(BlockType type, String text) {
        return new Block(type, text, null, null, null, null);
    }

    private static Block table(String title, PdfLayout.Column... columns) {
        return new Block(BlockType.TABLE, title, "holdings", List.of(columns), null, null);
    }

    private static Block chart(ChartKind kind, String x, boolean horizontal, String... y) {
        return new Block(BlockType.CHART, "Chart of " + x, "holdings", null, null, new Chart(kind, x, List.of(y), horizontal));
    }

    private static PdfLayout layout(boolean landscape, Block... blocks) {
        return new PdfLayout(Paper.A4, landscape, "Risk {{ day }}", "Internal", List.of(blocks));
    }

    private static byte[] make(PdfLayout layout, Map<String, Object> values) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfDocument.write(layout, values, "Report", out);
        return out.toByteArray();
    }

    private static String read(byte[] pdf, int page) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper reader = new PDFTextStripper();
            reader.setSortByPosition(true);
            reader.setStartPage(page);
            reader.setEndPage(page);
            return reader.getText(document);
        }
    }

    private static int pages(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        }
    }

    @Test
    void showsEveryKindOfPart() throws IOException {
        byte[] pdf = make(layout(false,
                text(BlockType.HEADING, "Exposure report"),
                text(BlockType.TEXT, "Close of business {{ day | format: 'd MMMM yyyy' }}. The final office figures cover {{ holdings.size }} holdings.\n\nSecond paragraph."),
                text(BlockType.TEXT, "{% if none.size > 0 %}Not shown{% endif %}"),
                new Block(BlockType.FIGURES, null, null, null, List.of(new Figure("Total exposure", "{{ holdings.exposure | sum | format: '#,##0' }}"), new Figure("Holdings", "{{ holdings.size }}")), null),
                text(BlockType.SUBHEADING, "By industry"),
                chart(ChartKind.BAR, "industry", true, "exposure"),
                table("Largest holdings", new PdfLayout.Column("industry", "Industry", null, false), new PdfLayout.Column("holder", null, "", false),
                        new PdfLayout.Column("traded", "Traded", "d MMM yyyy", false), new PdfLayout.Column("exposure", "Exposure", "#,##0.00", true)),
                text(BlockType.PAGE_BREAK, null), text(BlockType.PAGE_BREAK, null),
                chart(ChartKind.BAR, "industry", false, "exposure", "change"),
                chart(ChartKind.LINE, "traded", false, "exposure", "change")), values(12));
        Path kept = Path.of("target", "sample.pdf");
        Files.write(kept, pdf);
        assertThat(pages(pdf)).isEqualTo(2);
        assertThat(read(pdf, 1)).contains("Risk 30 Dec 2026", "Internal", "Page 1 of 2", "Exposure report", "30 December 2026", "final office figures cover 12 holdings", "Second paragraph.")
                .contains("Total exposure", "654,523,206", "Οργανισμός Привет Łódź").doesNotContain("Not shown", "{{");
        assertThat(read(pdf, 2)).contains("Chart of industry", "exposure", "change", "Banking", "Page 2 of 2");
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Report");
            assertThat(document.getDocumentCatalog().getOpenAction()).isNull();
        }
    }

    @Test
    void repeatsHeadingsAndAddsATotalOnTheLastPage() throws IOException {
        byte[] pdf = make(layout(true, table(null, new PdfLayout.Column("holder", "Held by", null, false), new PdfLayout.Column("exposure", null, "#,##0", true))), values(100));
        int last = pages(pdf);
        assertThat(last).isGreaterThan(2);
        for (int page = 1; page <= last; page++) {
            assertThat(read(pdf, page)).contains("Held by");
        }
        assertThat(read(pdf, 1)).doesNotContain("Total");
        assertThat(read(pdf, last)).contains("Total", "Holder 99");
    }

    @Test
    void copesWithNoRowsAndCharactersItCannotShow() throws IOException {
        Map<String, Object> values = values(1);
        values.put("odd", "a\u0007b 漢 न \u200bc\td");
        Block emptyTable = new Block(BlockType.TABLE, "T", "none", null, null, null);
        Block emptyChart = new Block(BlockType.CHART, "C", "none", null, null, new Chart(null, "industry", List.of("exposure"), false));
        String text = read(make(layout(false, text(BlockType.TEXT, "{{ odd }}"), emptyTable, emptyChart), values), 1);
        assertThat(text).contains("ab ? ? c d", "There are no rows.", "There is nothing to chart.", "industry", "traded");
    }

    @Test
    void saysHowManyBarsWereLeftOut() throws IOException {
        assertThat(read(make(layout(false, chart(ChartKind.BAR, "holder", true, "exposure")), values(300)), 1)).contains("The first 40 of 300 are shown.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            exposure | nothing   | There is no column 'nothing'
            industry | industry  | column 'industry' has no numbers to draw
            """)
    void saysWhichPartIsWrong(String x, String y, String problem) {
        PdfLayout layout = layout(false, text(BlockType.HEADING, "A"), chart(ChartKind.BAR, x, false, y));
        Map<String, Object> values = values(3);
        assertThatThrownBy(() -> make(layout, values)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Part 2 (chart): ").hasMessageContaining(problem);
    }

    @Test
    void refusesWhatCannotBeRead() {
        Map<String, Object> values = values(3);
        PdfLayout.Column wide = new PdfLayout.Column("exposure", null, null, false);
        PdfLayout crowded = layout(false, table(null, IntStream.range(0, 40).mapToObj(i -> wide).toArray(PdfLayout.Column[]::new)));
        assertThatThrownBy(() -> make(crowded, values)).hasMessageContaining("40 columns do not fit on the page. Choose at most 16");
        PdfLayout format = layout(false, table(null, new PdfLayout.Column("industry", null, "#,##0", false)));
        assertThatThrownBy(() -> make(format, values)).hasMessageContaining("Part 1 (table): column 'industry': only numbers and dates can have a format");
        PdfLayout figure = layout(false, new Block(BlockType.FIGURES, null, null, null, List.of(new Figure("A", "x".repeat(300))), null));
        assertThatThrownBy(() -> make(figure, values)).hasMessageContaining("too long for a key figure");
        PdfLayout missing = layout(false, new Block(BlockType.TABLE, null, "day", null, null, null));
        assertThatThrownBy(() -> make(missing, values)).hasMessageContaining("step 'day' has no rows here");
    }

    @Test
    void showsAllRowsThatAStepCanPassOn() throws IOException {
        byte[] pdf = make(layout(false, table("All")), values(QueryTable.MAX_ROWS));
        assertThat(read(pdf, pages(pdf))).contains("Holder 49999");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            0         | 60043600  | true  | 0, 20M, 40M, 60M, 80M
            52490400  | 60043600  | false | 52M, 54M, 56M, 58M, 60M, 62M
            -3        | 7         | true  | -4, -2, 0, 2, 4, 6, 8
            0.12      | 0.31      | false | 0.1, 0.15, 0.2, 0.25, 0.3, 0.35
            1000      | 1010      | false | 1K, 1.002K, 1.004K, 1.006K, 1.008K, 1.01K
            5         | 5         | false | 5, 6, 7, 8, 9, 10
            """)
    void choosesRoundNumbersForAxes(double low, double high, boolean fromZero, String expected) {
        PdfScale scale = PdfScale.of(DoubleStream.of(low, high), fromZero, 5);
        assertThat(String.join(", ", scale.ticks().stream().map(scale::text).toList())).isEqualTo(expected);
        assertThat(scale.part(scale.from())).isZero();
        assertThat(scale.part(scale.to())).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"60043600,60M", "1234567,1.23M", "-2500,-2.5K", "0.5,0.5", "12,12", "999999999999999,'1,000T'", "0,0"})
    void shortensNumbers(double value, String expected) {
        assertThat(PdfScale.compact(value)).isEqualTo(expected);
    }
}
