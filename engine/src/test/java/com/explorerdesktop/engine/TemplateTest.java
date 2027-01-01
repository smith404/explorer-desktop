// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.QueryParameters;
import com.explorerdesktop.engine.query.QueryTable;
import com.explorerdesktop.engine.query.StepQuery;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks that templates make the right query and that nothing entered can change what a query does. */
class TemplateTest {

    private static final String INPUTS = """
            [{"name":"group_by","type":"TEXT","list":"Breakdowns"},{"name":"measure","type":"TEXT"},
             {"name":"countries","type":"TEXT","multiple":true,"list":"Countries"},{"name":"from","type":"DATE"},{"name":"top","type":"INTEGER"},
             {"name":"notches","type":"TABLE","parent":"countries","columns":[{"name":"notch","type":"INTEGER","defaultValue":"0"}]}]""";

    private static ToolDefinition tool(StepType type, String code, String... after) {
        ToolDefinition inputs = ToolDefinition.fromJson("{\"schemaVersion\":1,\"retention\":{\"days\":30},\"inputs\":" + INPUTS + "}");
        return new ToolDefinition(1, inputs.inputs(), List.of(new StepSpec("trades", null, StepType.SCRIPT, null, "x", null, List.of()),
                new StepSpec("q", null, type, "db", code, null, List.of(after))), null, null);
    }

    private static Map<String, Object> values(Map<String, Object> submitted) {
        Map<String, Object> values = new HashMap<>(InputValues.parse(tool(StepType.SQL, "x").inputs(), submitted));
        values.put("trades", trades());
        return values;
    }

    private static QueryTable trades() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("code", "IT");
        first.put("Total Amount", 1.5);
        first.put("at", LocalDateTime.of(2026, 1, 31, 0, 0));
        Map<String, Object> second = new LinkedHashMap<>(first);
        second.put("code", "O'Neil");
        second.put("Total Amount", null);
        second.put("at", LocalDateTime.of(2026, 1, 31, 17, 30));
        return QueryTable.of(List.of(Column.of("code", ColumnType.STRING), Column.of("Total Amount", ColumnType.DOUBLE),
                Column.of("at", ColumnType.TIMESTAMP)), List.of(first, second));
    }

    private static String sql(String text, Map<String, Object> submitted) {
        return QueryParameters.sql(text, values(submitted)).readable();
    }

    private static List<String> problems(StepType type, String code, String... after) {
        return DefinitionValidator.problems(tool(type, code, after));
    }

    @Test
    void writesOnlyWhatWasChosen() {
        String text = """
                SELECT {{ group_by | column }}, SUM(amount) FROM trade WHERE 1 = 1
                {%- if countries %} AND country IN ({{ countries }}){% endif %}
                {%- if from %} AND day >= {{ from }}{% else %} AND day IS NOT NULL{% endif %}
                GROUP BY {{ group_by | column }}""";
        var query = QueryParameters.sql(text, values(Map.of("group_by", "industry", "countries", List.of("IT", "FR"), "from", "2026-01-31")));
        assertThat(query.sql()).contains("SELECT [industry], SUM", "country IN (?,?)", "day >= ?", "GROUP BY [industry]").doesNotContain("IS NOT NULL", "t__");
        assertThat(query.values()).containsExactly("IT", "FR", LocalDate.of(2026, 1, 31));
        assertThat(query.readable()).contains("country IN (N'IT',N'FR')", "day >= '2026-01-31'");
        assertThat(sql(text, Map.of("group_by", "country"))).contains("day IS NOT NULL").doesNotContain("country IN");
    }

    @ParameterizedTest
    @ValueSource(strings = {"x'; DROP TABLE run; --", "x]; DROP TABLE run; --", "{{ from }}", "@t__1", "?"})
    void enteredTextCannotChangeAQuery(String entered) {
        Map<String, Object> values = values(Map.of("measure", entered, "group_by", entered));
        var sql = QueryParameters.sql("SELECT {{ group_by | column }} WHERE a = {{ measure }}", values);
        assertThat(sql.sql()).isEqualTo("SELECT [" + entered.replace("]", "]]") + "] WHERE a = ?");
        assertThat(sql.values()).containsExactly(entered);
        assertThat(sql.readable()).endsWith("a = N'" + entered.replace("'", "''") + "'");
        var dax = QueryParameters.dax("{{ group_by | table }}{{ group_by | column }} = {{ measure }}", values);
        assertThat(dax.dax()).isEqualTo("'%s'[%s] = @t__3".formatted(entered.replace("'", "''"), entered.replace("]", "]]")));
        assertThat(dax.values()).containsExactly(Map.entry("t__3", entered));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a = '{{ measure }}'", "a LIKE '%{{ measure }}%'", "SELECT [{{ group_by | column }}]", "\"{{ measure }}\""})
    void refusesValuesInsideQuotes(String code) {
        assertThat(problems(StepType.SQL, code)).singleElement().asString().contains("quotes");
        Map<String, Object> values = values(Map.of("measure", "m", "group_by", "g"));
        assertThatThrownBy(() -> QueryParameters.sql(code, values)).hasMessageContaining("{{ }}");
        assertThat(problems(StepType.SQL, "SELECT 1 -- " + code.replace("'", "").replace("\"", ""))).isEmpty();
    }

    @Test
    void readsTheResultOfAnEarlierStep() {
        var query = QueryParameters.sql("FROM h JOIN {{ trades }} AS t ON t.code = h.code WHERE h.code IN ({{ trades.code }})", values(Map.of()));
        assertThat(query.sql()).contains("JOIN (SELECT * FROM OPENJSON(?) WITH ([code] NVARCHAR(4000) '$[0]', [Total Amount] FLOAT '$[1]', [at] DATETIME2(6) '$[2]')) AS t",
                "IN (SELECT [code] FROM OPENJSON(?) WITH ([code] NVARCHAR(4000) '$[0]'))");
        assertThat(query.values()).containsExactly("[[\"IT\",1.5,\"2026-01-31\"],[\"O'Neil\",null,\"2026-01-31T17:30\"]]", "[[\"IT\"],[\"O'Neil\"]]");
        var dax = QueryParameters.dax("IN {{{ trades.code }}} || {{{ trades }}}", values(Map.of()));
        assertThat(dax.dax()).startsWith("IN {@t__1__1, @t__1__2} || {(@t__2__1__1, @t__2__1__2, @t__2__1__3), (@t__2__2__1");
        assertThat(dax.values()).containsEntry("t__1__2", "O'Neil").containsEntry("t__2__1__2", new BigDecimal("1.5")).containsEntry("t__2__2__2", null);
        assertThat(dax.readable()).contains("{\"IT\", \"O'Neil\"}", "(\"IT\", 1.5, DATE(2026, 1, 31))", "BLANK(), (DATE(2026, 1, 31) + TIME(17, 30, 0)))");
    }

    @Test
    void repeatsOverRowsAndLists() {
        String text = "CASE{% for n in notches %}{% unless n.notch == 0 %} WHEN c = {{ n.key }} THEN {{ n.notch }}{% endunless %}{% endfor %} ELSE 0 END";
        assertThat(sql(text, Map.of("countries", List.of("IT", "FR"), "notches", List.of(Map.of("key", "IT", "notch", -2)))))
                .isEqualTo("CASE WHEN c = N'IT' THEN -2 ELSE 0 END");
        String joined = "{% for c in countries %}{{ forloop.index }}={{ c }}{% if forloop.last %}.{% else %}, {% endif %}{% endfor %}";
        assertThat(sql(joined, Map.of("countries", List.of("IT", "FR")))).isEqualTo("1=N'IT', 2=N'FR'.");
        assertThat(sql("{% for t in trades %}{{ t['Total Amount'] | default: 0 }};{% endfor %}", Map.of())).isEqualTo("1.5;0;");
        assertThat(sql("{% assign n = trades.size %}{% assign c = trades.code.first %}TOP ({{ n }}) {{ c }} {{ countries.first }} {{ trades | size }}", Map.of()))
                .isEqualTo("TOP (2) N'IT' NULL 2");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {"top > 5 and top <= 10|true", "top == 10.0|true", "top != 10|false", "top < 5 or measure == 'm'|true", "measure contains 'x'|false",
            "countries contains 'IT'|true", "countries contains \"FR\"|false", "countries.size >= 2|false", "from > '2026-01-01'|true", "group_by == nil|true",
            "group_by != nil|false", "group_by > 1|false", "notches|true", "trades.code|true", "group_by|false", "measure > 3|true", "true|true", "top == -10|false"})
    void comparesValues(String condition, boolean expected) {
        Map<String, Object> submitted = Map.of("top", "10", "measure", "m", "countries", List.of("IT"), "from", "2026-01-31");
        assertThat(sql("{% if " + condition + " %}yes{% elsif false %}no{% else %}no{% endif %}", submitted)).isEqualTo(expected ? "yes" : "no");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '~', quoteCharacter = '`', value = {"{% if countries %}~line 1: 'if' is never closed", "{{ countries~'{{' is never closed", "{% case x %}~'case' cannot be used here",
            "{{ measure | upcase }}~no filter 'upcase'", "{{ countries extra }}~'extra' is not expected", "{% if top > 1 and top < 2 or top == 3 %}x{% endif %}~either 'and' or 'or'",
            "{{ }}~something is missing", "{% for 1 in x %}{% endfor %}~expected a name", "{{ 'abc }}~a quote is never closed", "{% endif %}~'endif' cannot be used here",
            "{{ nothing }}~'nothing', which is not an input or a step", "{{ trades.code }}~reads step 'trades' but is not linked", "{{ measure | column }}~must use a shared list",
            "{% for n in notches %}{{ n.notch | column }}{% endfor %}~must use a shared list", "{{ * }}~is not expected"})
    void explainsMistakesWhenSaving(String code, String message) {
        assertThat(problems(StepType.SQL, code)).singleElement().asString().contains(message);
    }

    @Test
    void explainsMistakesWhenRunning() {
        Map<String, Object> values = values(Map.of("measure", "m", "countries", List.of("IT")));
        Map<String, String> wrong = Map.of("a\n{{ trades.missing }}", "line 2: There is no column 'missing'. The columns are: code, Total Amount, at",
                "{% for t in trades %}{{ t }}{% endfor %}", "whole row", "{% for t in trades %}{{ t.missing }}{% endfor %}", "no column 'missing'",
                "{% for m in measure %}{% endfor %}", "only a list or table", "{{ measure.size.more }}", "single value", "{{ group_by | column }}", "cannot be the name");
        wrong.forEach((text, message) -> assertThatThrownBy(() -> QueryParameters.sql(text, values)).as(text).hasMessageContaining(message));
        String nested = "{% for a in many %}".repeat(3) + "{% endfor %}".repeat(3);
        Map<String, Object> many = Map.of("many", java.util.stream.IntStream.range(0, 100).boxed().toList());
        assertThatThrownBy(() -> QueryParameters.sql(nested, many)).hasMessageContaining("too many times");
        Map<String, Object> longText = Map.of("trades", QueryTable.of(List.of(Column.of("a", ColumnType.STRING)), List.of(Map.of("a", "x".repeat(4001)))));
        assertThatThrownBy(() -> QueryParameters.sql("{{ trades }}", longText)).hasMessageContaining("too long");
    }

    @Test
    void acceptsNamesFromListsAndLinkedSteps() {
        assertThat(problems(StepType.SQL, "{{ group_by | column }}{% for n in notches %}{{ n.key | column }}{% endfor %}{% comment %} later {% endcomment %}")).isEmpty();
        assertThat(problems(StepType.DAX, "{% assign c = trades.code.first %}{{ c | column }} {{ trades.code.size }} {{ top }}", "trades")).isEmpty();
    }

    @Test
    void loadsOnlyTheResultsAQueryReads() {
        StepSpec reads = new StepSpec("q", null, StepType.SQL, "db", "IN ({{ trades.code }})", null, List.of("trades", "other"));
        assertThat(StepQuery.stepsRead(reads)).containsExactly("trades");
        assertThat(StepQuery.readable(reads, StepQuery.values(reads, Map.of(), id -> trades()))).contains("O''Neil");
        StepSpec path = new StepSpec("f", null, StepType.STORAGE, "db", "in/{{ top }}/{{ trades.code.first }}.csv", null, List.of("trades"));
        assertThat(StepQuery.readable(path, StepQuery.values(path, Map.of("top", 1L), id -> trades()))).isEqualTo("in/1/IT.csv");
        assertThat(StepQuery.readable(new StepSpec("s", null, StepType.SCRIPT, null, "{{", null, Arrays.asList("trades")), Map.of())).isNull();
    }
}
