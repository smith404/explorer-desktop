// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.TableValue;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.QueryParameters;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Checks lists, tables and designed pages. */
class DesignTest {

    private static final String INPUTS = """
            [{"name":"regions","type":"TEXT","multiple":true,"list":"Regions"},
             {"name":"countries","type":"TEXT","multiple":true,"required":true,"list":"Countries","parent":"regions"},
             {"name":"days","type":"DATE","multiple":true,"defaultValue":"2026-01-30, 2026-01-31"},
             {"name":"shift","type":"INTEGER","min":-5,"max":5,"defaultValue":"0"},
             {"name":"notches","type":"TABLE","parent":"countries",
              "columns":[{"name":"notch","type":"INTEGER","defaultValue":"0","min":-10,"max":10}]}]""";

    private static ToolDefinition tool(String inputs, String code, String page) {
        return ToolDefinition.fromJson("""
                {"schemaVersion":1,"retention":{"days":30},"inputs":%s,"steps":[{"id":"a","type":"SQL","connection":"db","code":"%s"}],"page":%s}"""
                .formatted(inputs, code, page));
    }

    private static Map<String, Object> parse(Map<String, ?> submitted) {
        return InputValues.parse(tool(INPUTS, "SELECT 1 a", "null").inputs(), submitted);
    }

    private static String problems(String inputs, String code, String page) {
        return String.join("\n", DefinitionValidator.problems(tool(inputs, code, page)));
    }

    @Test
    void readsListsAndTables() {
        var values = parse(Map.of("countries", List.of("IT", "FR", "IT"), "notches", List.of(Map.of("key", "FR", "notch", -2))));
        assertThat(values).containsEntry("countries", List.of("IT", "FR")).containsEntry("regions", List.of())
                .containsEntry("days", List.of(LocalDate.of(2026, 1, 30), LocalDate.of(2026, 1, 31)));
        assertThat(((TableValue) values.get("notches")).rows())
                .containsExactly(Map.of("key", "IT", "notch", 0L), Map.of("key", "FR", "notch", -2L));
    }

    @Test
    void clicksNeedSomethingToWorkOn() {
        String page = """
                {"widgets":[{"id":"r","type":"RUN","x":0,"y":0,"w":2,"h":1},{"id":"c","type":"CHART","step":"a","x":0,"y":1,"w":2,"h":1,"options":{"click":"input","clickInput":"%s"}},
                 {"id":"g","type":"GRID","step":"a","x":0,"y":2,"w":2,"h":1,"options":{"click":"filter"%s}}]}""";
        assertThat(problems(INPUTS, "SELECT 1 a", page.formatted("notches", ""))).contains("'c' needs an input to fill in", "'g' needs a column to click");
        assertThat(problems(INPUTS, "SELECT 1 a", page.formatted("countries", ",\"clickColumn\":\"a\""))).doesNotContain("when it is clicked", "column to click");
    }

    @Test
    void refusesBadListsAndTables() {
        Map<String, Object> none = Map.of("countries", List.of());
        assertThatThrownBy(() -> parse(none)).hasMessageContaining("'countries' is required");
        Map<String, Object> stray = Map.of("countries", List.of("IT"), "notches", List.of(Map.of("key", "DE", "notch", 1)));
        assertThatThrownBy(() -> parse(stray)).hasMessageContaining("'DE'");
        Map<String, Object> large = Map.of("countries", List.of("IT"), "notches", List.of(Map.of("key", "IT", "notch", 11)));
        assertThatThrownBy(() -> parse(large)).hasMessageContaining("at most 10");
        Map<String, Object> noKey = Map.of("countries", List.of("IT"), "notches", List.of(Map.of("notch", 1)));
        assertThatThrownBy(() -> parse(noKey)).hasMessageContaining("key");
        Map<String, Object> notRows = Map.of("countries", List.of("IT"), "notches", "x");
        assertThatThrownBy(() -> parse(notRows)).hasMessageContaining("rows");
        Map<String, Object> several = Map.of("countries", List.of("IT"), "shift", List.of(1, 2));
        assertThatThrownBy(() -> parse(several)).hasMessageContaining("single value");
        Map<String, Object> low = Map.of("countries", List.of("IT"), "shift", -6);
        assertThatThrownBy(() -> parse(low)).hasMessageContaining("at least -5");
        Map<String, Object> tooMany = Map.of("countries", IntStream.range(0, 5001).mapToObj(String::valueOf).toList());
        assertThatThrownBy(() -> parse(tooMany)).hasMessageContaining("5,000");
    }

    @Test
    void expandsListsAndTablesInSql() {
        var values = parse(Map.of("countries", List.of("IT", "FR"), "notches", List.of(Map.of("key", "FR", "notch", -2))));
        var query = QueryParameters.sql("""
                SELECT * FROM t JOIN {{ notches }} AS n(country, notch) ON 1=1
                WHERE c IN ({{ countries }}) AND ({{ regions.size }} = 0 OR r IN ({{ regions }})) AND s = {{ shift }}""", values);
        assertThat(query.sql()).contains("JOIN (SELECT * FROM OPENJSON(?) WITH ([key] NVARCHAR(4000) '$[0]', [notch] BIGINT '$[1]')) AS n", "c IN (?,?)", "(? = 0 OR r IN (NULL))", "s = ?");
        assertThat(query.values()).containsExactly("[[\"IT\",0],[\"FR\",-2]]", "IT", "FR", 0L, 0L);
        var many = Map.<String, Object>of("c", IntStream.range(0, 2001).boxed().toList());
        assertThatThrownBy(() -> QueryParameters.sql("IN ({{ c }})", many)).hasMessageContaining("Choose fewer");
        var empty = new TableValue(tool(INPUTS, "x", "null").inputs().getLast().columns(), List.of());
        assertThat(QueryParameters.sql("FROM {{ n }} AS n(a, b)", Map.of("n", empty)).sql())
                .startsWith("FROM (SELECT * FROM OPENJSON(?) WITH (").endsWith(") AS n(a, b)");
    }

    @Test
    void expandsListsAndTablesInDax() {
        var values = parse(Map.of("countries", List.of("IT", "FR")));
        var query = QueryParameters.dax("C[Code] IN {{{ countries }}} && {{{ notches }}} && {{{ regions }}} && {{ regions.size }} = 0 && {{ shift }}", values);
        assertThat(query.dax()).isEqualTo("C[Code] IN {@t__1__1, @t__1__2} && {(@t__2__1__1, @t__2__1__2), "
                + "(@t__2__2__1, @t__2__2__2)} && {BLANK()} && @t__4 = 0 && @t__5");
        assertThat(query.values()).containsEntry("t__1__2", "FR").containsEntry("t__2__2__2", 0L)
                .containsEntry("t__4", 0L).containsEntry("t__5", 0L);
    }

    @Test
    void acceptsAGoodDesign() {
        String page = """
                {"widgets":[{"id":"p","type":"PANEL","x":0,"y":0,"w":12,"h":5},
                 {"id":"c","type":"INPUT","parent":"p","input":"countries","x":0,"y":0,"w":4,"h":2},
                 {"id":"r","type":"RUN","x":0,"y":5,"w":2,"h":1},
                 {"id":"g","type":"CHART","step":"a","x":0,"y":6,"w":12,"h":6,"options":{"kind":"bar"}}]}""";
        assertThat(problems(INPUTS, "SELECT 1 a WHERE {{ countries.size }} = 0", page)).isEmpty();
        ToolDefinition tool = tool(INPUTS, "SELECT 1 a", page);
        assertThat(ToolDefinition.fromJson(tool.toJson())).isEqualTo(tool);
        assertThat(tool.listNames()).containsExactly("Regions", "Countries");
    }

    @Test
    void reportsPageProblems() {
        assertThat(problems(INPUTS, "SELECT 1 a", """
                {"widgets":[{"id":"a","type":"PANEL","parent":"b","x":0,"y":0,"w":12,"h":5},{"id":"b","type":"PANEL","parent":"a","x":9,"y":0,"w":5,"h":5},
                 {"id":"g","type":"GRID","step":"zzz","x":0,"y":0,"w":1,"h":1},{"id":"i","type":"INPUT","input":"shift","x":0,"y":0,"w":1,"h":1},
                 {"id":"j","type":"INPUT","input":"shift","x":0,"y":0,"w":1,"h":1},{"id":"k","type":"INPUT","input":"no","x":0,"y":0,"w":1,"h":1}]}"""))
                .contains("cannot hold it", "outside the page", "needs a step", "needs an input", "on the page twice", "Run button", "'countries' is not on the page");
        assertThat(problems(INPUTS, "SELECT 1 a", "{\"widgets\":[{\"id\":\"a\",\"type\":\"RUN\",\"w\":1,\"h\":1},{\"id\":\"a\",\"type\":\"RUN\",\"w\":1,\"h\":1}]}"))
                .contains("its own id");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"name":"b","type":"BOOLEAN","multiple":true}                                   | yes or no
            {"name":"p","type":"TEXT","list":"L","parent":"q"}                              | narrowed by another input
            {"name":"t","type":"TABLE"}                                                     | supply its rows
            {"name":"t","type":"TABLE","columns":[{"name":"key","type":"TEXT"}]}            | used twice
            {"name":"t","type":"TABLE","columns":[{"name":"x","type":"TABLE"}]}             | simple type
            {"name":"n","type":"INTEGER","defaultValue":"9","max":5}                        | at most 5
            """)
    void reportsInputProblems(String input, String problem) {
        assertThat(problems("[" + input + "]", "SELECT 1 a", "null")).contains(problem);
    }

    @Test
    void checksLists() {
        String list = "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":%s,\"list\":%s}";
        String step = "[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"db\",\"code\":\"SELECT 1 a\"}]";
        assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted("[]", "{\"items\":[{\"value\":\"A\"}]}")))).isEmpty();
        assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted(step, "{\"valueColumn\":\"a\"}")))).isEmpty();
        assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted(step, "{}")))).asString().contains("holds the list's values");
        assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted("[]", "{}")))).asString().contains("either values or a query");
        assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted("[]", "{\"items\":[{\"value\":\"A\"},{\"value\":\"A\"}]}"))))
                .asString().contains("repeated");
    }

    @Test
    void namesPageSettingsThatWouldBeIgnored() {
        String page = """
                {"widgets":[{"id":"r","type":"RUN","x":0,"y":0,"w":2,"h":2},{"id":"c","type":"CHART","step":"a","x":1,"y":1,"w":2,"h":2,
                 "options":{"kind":"donut","colour":"red","y":"n","stacked":"yes","decimals":"2","x":5}}]}""";
        assertThat(problems(INPUTS, "SELECT 1 a", page)).contains("Page items 'r' and 'c' overlap", "option 'kind' that is not one of area, bar, heatmap, line, pie, pivot, scatter, treemap, waterfall",
                "unknown option 'colour'", "a list of texts for option 'y'", "true or false for option 'stacked'", "a number for option 'decimals'", "text for option 'x'");
    }

    @Test
    void reportsMissingNames() {
        assertThat(problems("[{\"type\":\"TEXT\"}]", "SELECT 1 a", "null")).isNotEmpty();
    }
}
