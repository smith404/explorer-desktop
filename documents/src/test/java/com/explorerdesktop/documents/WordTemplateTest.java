// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.engine.query.QueryTable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WordTemplateTest {

    private static final String TYPES = "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>";
    static final Map<String, Object> VALUES = values();

    private static Map<String, Object> values() {
        Map<String, Object> values = new HashMap<>();
        values.put("day", LocalDate.of(2026, 1, 31));
        values.put("countries", List.of("France", "Italy"));
        values.put("none", List.of());
        values.put("note", null);
        values.put("urgent", true);
        values.put("holdings", table(List.of("name", "exposure", "region"), List.of("Alpha & Sons", new BigDecimal("1234567.891"), "EU"),
                List.of("Beta <Ltd>", new BigDecimal("20.5"), "AS"), List.of("=1+1", new BigDecimal("3"), "EU")));
        values.put("empty", table(List.of("name", "exposure")));
        values.put("totals", table(List.of("exposure"), List.of(new BigDecimal("1234591.391"))));
        return values;
    }

    @SafeVarargs
    static QueryTable table(List<String> columns, List<Object>... rows) {
        return QueryTable.of(columns.stream().map(c -> Column.of(c, c.equals("exposure") ? ColumnType.DOUBLE : ColumnType.STRING)).toList(),
                java.util.Arrays.stream(rows).map(row -> {
                    Map<String, Object> cells = new LinkedHashMap<>();
                    for (int i = 0; i < columns.size(); i++) {
                        cells.put(columns.get(i), row.get(i));
                    }
                    return cells;
                }).toList());
    }

    static byte[] zip(Map<String, String> parts) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] word(String body, String... others) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>(Map.of("[Content_Types].xml", TYPES, "word/document.xml", "<w:document><w:body>" + body + "</w:body></w:document>"));
        for (int i = 0; i < others.length; i += 2) {
            parts.put(others[i], others[i + 1]);
        }
        return zip(parts);
    }

    private static String p(String... runs) {
        StringBuilder text = new StringBuilder("<w:p>");
        for (String run : runs) {
            text.append("<w:r><w:rPr><w:b/></w:rPr><w:t>").append(run).append("</w:t></w:r>");
        }
        return text.append("</w:p>").toString();
    }

    private static String row(String... cells) {
        StringBuilder text = new StringBuilder("<w:tr>");
        for (String cell : cells) {
            text.append("<w:tc>").append(p(cell)).append("</w:tc>");
        }
        return text.append("</w:tr>").toString();
    }

    private static String table(String... rows) {
        return "<w:tbl><w:tblPr/><w:tblGrid/>" + String.join("", rows) + "</w:tbl>";
    }

    private static String fill(byte[] template) throws IOException {
        return fill(template, "word/document.xml");
    }

    private static String fill(byte[] template, String part) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeTemplate.read(template).fill(VALUES, out);
        return new String(OfficeFile.reopen(out.toByteArray()).parts().get(part), StandardCharsets.UTF_8);
    }

    /** Only the words: a slash between paragraphs and a bar after each cell. */
    private static String words(String xml) {
        return xml.replaceAll("</w:tc>", "|").replaceAll("</w:p>|<w:p/>", "/").replaceAll("<[^>]*>", "").strip();
    }

    private static String filled(String... body) throws IOException {
        return words(fill(word(String.join("", body))));
    }

    @Test
    void joinsTagsThatWordHasSplit() throws IOException {
        assertThat(filled(p("On {", "{ da", "y }}: {{ totals.exposure | format: ‘#,##0.0", "0’ }}!"))).isEqualTo("On 31 Jan 2026: 1,234,591.39!/");
        assertThat(filled(p("{{ countries }}; {{ note }}{{ note | default: “none” }}; {{ urgent }}; {{ holdings.exposure | sum | format: '0' }}")))
                .isEqualTo("France, Italy; none; Yes; 1234591/");
        assertThat(filled(p("{{ day | format: 'd MMMM yyyy' }} {{ holdings.size }} {{ totals.exposure }}"))).isEqualTo("31 January 2026 3 1234591.391/");
    }

    @Test
    void repeatsARowParagraphsOrWords() throws IOException {
        assertThat(filled(table(row("Name", "Exposure"), row("{% for h in holdings %}{{ h.name }}", "{{ h.exposure }}{% endfor %}"), row("Total", "{{ holdings.exposure | sum }}"))))
                .isEqualTo("Name/|Exposure/|Alpha &amp; Sons/|1234567.891/|Beta &lt;Ltd&gt;/|20.5/|=1+1/|3/|Total/|1234591.391/|");
        assertThat(filled(table(row("{% for h in holdings %}", ""), row("{{ forloop.index }}", "{{ h.name }}"), row("{% endfor %}", "")))).startsWith("1/|Alpha").endsWith("3/|=1+1/|");
        assertThat(filled(p("{% for c in countries %}"), p("Country {{ c }}"), p("{% endfor %}"), p("End"))).isEqualTo("Country France/Country Italy/End/");
        assertThat(filled(p("Of {% for c in countries %}{{ c }}{% unless forloop.last %} and {% endunless %}{% endfor %}."))).isEqualTo("Of France and Italy./");
        assertThat(filled(p("{% for c in countries %}{{ c }}:"), table(row("{% for h in holdings %}{% if h.region == 'AS' %}{{ h.name }}", "{% endif %}{% endfor %}x")), p("{% endfor %}")))
                .isEqualTo("France:/Beta &lt;Ltd&gt;/|x/|Italy:/Beta &lt;Ltd&gt;/|x/|");
    }

    @Test
    void leavesOutPartsThatDoNotApply() throws IOException {
        assertThat(filled(p("{% if none %}"), p("Chosen"), p("{% elsif urgent %}"), p("Urgent"), p("{% else %}"), p("Neither"), p("{% endif %}"))).isEqualTo("Urgent/");
        assertThat(filled(table(row("Head"), row("{% if none %}"), row("Hidden"), row("{% endif %}")))).isEqualTo("Head/|");
        assertThat(filled(p("{% comment %} for authors {% endcomment %}{% assign n = totals.exposure %}{{ n | format: '0' }}"))).isEqualTo("1234591/");
        // Without rows a table is left out, and a cell keeps the paragraph that Word needs.
        assertThat(fill(word(p("Before") + table(row("{% for h in empty %}{{ h.name }}", "{% endfor %}")) + p("After")))).doesNotContain("w:tbl").contains("Before", "After");
        String cell = fill(word("<w:tbl><w:tr><w:tc><w:tcPr/>" + p("{% for h in empty %}") + p("{{ h.name }}") + p("{% endfor %}") + "</w:tc><w:tc>" + table(row("in")) + "</w:tc></w:tr></w:tbl>"));
        assertThat(cell).contains("<w:tc><w:tcPr/><w:p/></w:tc>").contains("</w:tbl><w:p/></w:tc>");
    }

    @Test
    void keepsTheLookOfTheText() throws IOException {
        String xml = fill(word("<w:p w14:paraId=\"1\"><w:r><w:rPr><w:i/></w:rPr><w:t>a {% if urgent %}b{% endif %} c</w:t><w:br/></w:r></w:p>"
                + p("{% for c in countries %}") + "<w:p><w:r><w:drawing><wp:docPr id=\"7\" descr=\"{{ x }}\"/></w:drawing></w:r></w:p>" + p("{% endfor %}")));
        assertThat(xml).contains("<w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\">b</w:t>").contains("c</w:t><w:br/></w:r>").doesNotContain("paraId")
                .contains("id=\"1\"").contains("id=\"2\"").contains("&#123;&#123; x }}");
    }

    @Test
    void fillsHeadersTextBoxesAndLines() throws IOException {
        String header = "<w:hdr>" + p("Report of {{ day }}") + "</w:hdr>";
        assertThat(words(fill(word(p("x"), "word/header1.xml", header), "word/header1.xml"))).isEqualTo("Report of 31 Jan 2026/");
        String box = "<w:p><w:r><w:t>Outside {{ day }}</w:t></w:r><w:r><w:pict><w:txbxContent>" + p("{% if urgent %}Inside{% endif %}") + "</w:txbxContent></w:pict></w:r></w:p>";
        assertThat(filled(box)).isEqualTo("Outside 31 Jan 2026Inside//");
    }

    @Test
    void listsWhatItReadsAndWhere() throws IOException {
        OfficeTemplate template = OfficeTemplate.read(word(p("On {{ day }}") + table(row("{% for h in holdings %}{{ h.name }}", "{% endfor %}"))));
        assertThat(template.format()).isEqualTo(DocumentFormat.WORD);
        assertThat(template.fields()).extracting(f -> f.use().name() + f.use().parts() + " " + f.place())
                .containsExactly("day[] “On {{ day }}”", "holdings[] “{% for h in holdings %}{{ h.name }}”", "holdings[name] “{% for h in holdings %}{{ h.name }}”");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '~', quoteCharacter = '`', textBlock = """
            <w:p><w:r><w:t>{{ day </w:t></w:r></w:p> ~ never closed in the same paragraph
            <w:p><w:r><w:t>{% for h in holdings %}</w:t></w:r></w:p> ~ 'for' is never closed
            <w:p><w:r><w:t>{% endif %}</w:t></w:r></w:p> ~ has no tag before it
            <w:p><w:r><w:t>{% for h in holdings %}{% endif %}</w:t></w:r></w:p> ~ The last one that is open is 'for'
            <w:p><w:r><w:t>a {% if day %}</w:t></w:r></w:p><w:p><w:r><w:t>{% endif %}</w:t></w:r></w:p> ~ in a paragraph of its own
            <w:p><w:r><w:t>{% if day %}</w:t></w:r></w:p><w:p><w:r><w:t>a {% else %}</w:t></w:r></w:p><w:p><w:r><w:t>{% endif %}</w:t></w:r></w:p> ~ must be in a paragraph or row of its own
            <w:p><w:r><w:t>{{ day | column }}</w:t></w:r></w:p> ~ there is no filter 'column' here
            <w:p><w:r><w:t>{% if day %}a</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:r><w:t>b{% endif %}</w:t></w:r></w:p></w:tc></w:tr></w:tbl> ~ different parts of the document
            """)
    void explainsWrongTags(String body, String message) throws IOException {
        byte[] template = word(body);
        assertThatThrownBy(() -> OfficeTemplate.read(template)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message).hasMessageStartingWith("“");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '~', quoteCharacter = '`', textBlock = """
            {{ holdings }} ~ whole result
            {{ holdings.nothing }} ~ There is no column 'nothing'. The columns are: name, exposure, region
            {% for h in holdings %}{{ h }}{% endfor %} ~ whole row
            {{ countries | format: '0' }} ~ only numbers and dates can have a format
            {{ holdings.name | sum }} ~ only numbers can be added up
            {{ day | format: 'HH:mm' }} ~ does not suit a date
            """)
    void explainsValuesThatDoNotFit(String tag, String message) throws IOException {
        byte[] template = word(p(tag));
        assertThatThrownBy(() -> fill(template)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
    }

    @Test
    void refusesFilesThatCouldDoHarm() throws IOException {
        String relationship = "<Relationships><Relationship Id=\"a\" Type=\"http://x/%s\" Target=\"%s\" TargetMode=\"External\"/></Relationships>";
        assertRefused(word(p("a"), "word/vbaProject.bin", ""), "macros");
        assertRefused(word(p("a"), "word/activeX/activeX1.xml", "<a/>"), "controls");
        assertRefused(word(p("a"), "word/embeddings/oleObject1.bin", ""), "embedded file");
        assertRefused(word(p("a"), "word/embeddings/a.xlsx", "not a workbook"), ".docx or .xlsx");
        assertRefused(word(p("a"), "word/_rels/document.xml.rels", relationship.formatted("image", "https://example.com/a.png")), "outside the file");
        assertRefused(word(p("a"), "word/_rels/document.xml.rels", relationship.formatted("hyperlink", "file:///c:/a.exe")), "outside the file");
        assertRefused(word("<w:p><w:r><w:instrText>DDE</w:instrText></w:r><w:r><w:instrText>AUTO c:\\\\a</w:instrText></w:r></w:p>"), "field");
        assertRefused(word("<w:p><w:fldSimple w:instr=\"INCLUDETEXT a\"/></w:p>"), "field");
        assertRefused(word(p("a"), "word/comments.xml", "<w:comments>{{ day }}</w:comments>"), "cannot be filled in");
        assertRefused("<!DOCTYPE a [<!ENTITY b SYSTEM \"file:///etc/passwd\">]>".getBytes(StandardCharsets.UTF_8), "without a password");
        assertRefused(zip(Map.of("[Content_Types].xml", TYPES, "word/document.xml", "<!DOCTYPE a [<!ENTITY b SYSTEM \"file:///etc/passwd\">]><w:document>&b;</w:document>")), "damaged");
        assertRefused(zip(Map.of("a.txt", "")), "Use a .docx or .xlsx file");
        assertRefused(new byte[OfficeFile.MAX_BYTES + 1], "5 MB");
        assertRefused(zip(Map.of("[Content_Types].xml", TYPES, "word/document.xml", "<w:document/>", "word/bomb.bin", " ".repeat(61 * 1024 * 1024))), "too large");
    }

    private static void assertRefused(byte[] file, String reason) {
        assertThatThrownBy(() -> OfficeTemplate.read(file)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(reason);
    }

    @Test
    void allowsLinksAndForgetsWhichTemplateWordUsed() throws IOException {
        byte[] file = word(p("a"), "word/_rels/document.xml.rels", "<Relationships><Relationship Id=\"a\" Type=\"http://x/hyperlink\" Target=\"https://example.com\" TargetMode=\"External\"/></Relationships>",
                "word/_rels/settings.xml.rels", "<Relationships><Relationship Id=\"a\" Type=\"http://x/attachedTemplate\" Target=\"file:///C:/Users/sam/Company.dotx\" TargetMode=\"External\"/></Relationships>",
                "word/settings.xml", "<w:settings><w:attachedTemplate r:id=\"a\"/><w:zoom/></w:settings>");
        assertThat(fill(file, "word/settings.xml")).doesNotContain("attachedTemplate").contains("w:zoom");
        assertThat(fill(file, "word/_rels/settings.xml.rels")).doesNotContain("sam");
        assertThat(fill(file, "word/_rels/document.xml.rels")).contains("https://example.com");
    }
}
