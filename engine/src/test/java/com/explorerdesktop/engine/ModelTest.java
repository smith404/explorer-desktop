// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.InputType;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.QueryParameters;
import com.explorerdesktop.engine.step.DataSources;
import com.explorerdesktop.engine.step.SourceConnection;
import com.explorerdesktop.engine.step.SourceSettings;
import com.explorerdesktop.engine.step.StepException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ModelTest {

    private static StepSpec step(String id, StepType type, String code, String... dependsOn) {
        return new StepSpec(id, id, type, type == StepType.SCRIPT ? null : "db", code, null, List.of(dependsOn));
    }

    private static ToolDefinition tool(StepSpec... steps) {
        return new ToolDefinition(1, List.of(InputSpec.simple("day", InputType.DATE, true, null)), List.of(steps), null, null);
    }

    @Test
    void leavesTheRestOfAQueryAlone() {
        var result = QueryParameters.sql(
                "SELECT ':day', [a:b], \"x:y\" -- {{ day }}\n, geography::Point(1) /* :day */, @day FROM t WHERE d={{ day }} AND e={{ day }} AND s='it''s :day'", Map.of("day", "D"));
        assertThat(result.values()).containsExactly("D", "D");
        assertThat(result.sql()).contains("d=? AND e=?", "':day'", "geography::Point", "@day FROM", "it''s :day");
    }

    @Test
    void storagePathsRejectTraversal() {
        Map<String, Object> day = Map.of("day", LocalDate.of(2026, 1, 2));
        assertThat(QueryParameters.path("in/{{ day }}.csv", day)).isEqualTo("in/2026-01-02.csv");
        assertThat(QueryParameters.path("{% if day %}in/{{ day | format: 'yyyyMM' }}{% endif %}.csv", day)).isEqualTo("in/202601.csv");
        for (Object bad : List.of("../secret", "a/b", "..", ".", "", List.of("IT", "FR"), List.of())) {
            Map<String, Object> values = Map.of("day", bad);
            assertThatThrownBy(() -> QueryParameters.path("in/{{ day }}/x.csv", values)).as(String.valueOf(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        Map<String, Object> nothing = Collections.singletonMap("day", null);
        assertThatThrownBy(() -> QueryParameters.path("in/{{ day }}.csv", nothing)).hasMessageContaining("empty");
    }

    @Test
    void groupsStepsIntoWaves() {
        assertThat(tool(step("c", StepType.SCRIPT, "x", "a", "b"), step("a", StepType.SQL, "x"), step("b", StepType.SQL, "x"))
                .waves()).containsExactly(List.of("a", "b"), List.of("c"));
    }

    @Test
    void acceptsAValidToolAndRoundTripsJson() {
        ToolDefinition tool = tool(step("a", StepType.SQL, "SELECT {{ day }} d"));
        assertThat(DefinitionValidator.problems(tool)).isEmpty();
        assertThat(ToolDefinition.fromJson(tool.toJson())).isEqualTo(tool);
    }

    @Test
    void reportsEveryProblem() {
        var problems = DefinitionValidator.problems(new ToolDefinition(1,
                List.of(InputSpec.simple("n", InputType.INTEGER, false, "abc")),
                List.of(step("a", StepType.SQL, "SELECT {{ missing }}", "ghost"), step("a", StepType.SCRIPT, ""),
                        step("1x", StepType.STORAGE, "f.csv")), null, null));
        assertThat(String.join("\n", problems)).contains("valid number", "uses 'missing', which is not an input", "unknown step 'ghost'",
                "used twice", "has no code", "'1x' must start", "needs a file format");
    }

    @Test
    void everyToolSaysHowLongResultsAreKept() {
        String tool = "{\"schemaVersion\":1,%s\"steps\":[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"db\",\"code\":\"SELECT 1 x\"}]}";
        for (String wrong : List.of("", "\"retention\":{\"locked\":true},", "\"retention\":{\"days\":0},", "\"retention\":{\"days\":40000},")) {
            assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(tool.formatted(wrong)))).as(wrong).containsExactly("Say how long results are kept, from 1 to 36,525 days");
        }
        ToolDefinition locked = ToolDefinition.fromJson(tool.formatted("\"retention\":{\"days\":3653,\"locked\":true},"));
        assertThat(DefinitionValidator.problems(locked)).isEmpty();
        assertThat(locked.daysKept("LIVE")).isEqualTo(3653);
        assertThat(locked.daysKept("SANDBOX")).isEqualTo(90);
        assertThat(locked.locksResults("LIVE")).isTrue();
        assertThat(locked.locksResults("SANDBOX")).isFalse();
        assertThat(ToolDefinition.emptyList().daysKept("LIVE")).isEqualTo(30);
    }

    @Test
    void listsAreLoadedAgainAfterAnHourAtTheEarliest() {
        String list = "{\"schemaVersion\":1,\"steps\":[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"c\",\"code\":\"SELECT 1 x\"}],\"list\":{\"valueColumn\":\"x\",\"refreshHours\":%s}}";
        for (String fine : List.of("1", "8784", "null")) {
            assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted(fine)))).as(fine).isEmpty();
        }
        for (String wrong : List.of("0", "-1", "8785")) {
            assertThat(DefinitionValidator.problems(ToolDefinition.fromJson(list.formatted(wrong)))).as(wrong).containsExactly("Load the list again after 1 to 8,784 hours, or leave that empty");
        }
    }

    @Test
    void reportsLoops() {
        assertThat(DefinitionValidator.problems(tool(step("a", StepType.SCRIPT, "x", "b"), step("b", StepType.SCRIPT, "x", "a"))))
                .containsExactly("Steps depend on each other in a loop");
    }

    @Test
    void convertsInputs() {
        var specs = List.of(InputSpec.simple("i", InputType.INTEGER, true, "7"), InputSpec.simple("d", InputType.DECIMAL, true, null),
                InputSpec.simple("b", InputType.BOOLEAN, true, null), InputSpec.simple("t", InputType.TEXT, false, null));
        assertThat(InputValues.parse(specs, Map.of("d", "1.50", "b", "TRUE")))
                .containsEntry("i", 7L).containsEntry("d", new BigDecimal("1.50")).containsEntry("b", true).containsEntry("t", null);
        Map<String, String> unknown = Map.of("zzz", "1");
        assertThatThrownBy(() -> InputValues.parse(specs, unknown)).hasMessageContaining("Unknown input");
        Map<String, String> missing = Map.of();
        assertThatThrownBy(() -> InputValues.parse(specs, missing)).hasMessageContaining("'d' is required");
    }

    @Test
    void refusesValuesThatWouldFillTheMemory() {
        List<InputSpec> amount = List.of(InputSpec.simple("a", InputType.DECIMAL, true, null));
        for (Object value : List.of("1e999999999", "1e-999999999", "0e999999999", "9".repeat(39), "9".repeat(5_000), 1e300)) {
            Map<String, Object> submitted = Map.of("a", value);
            assertThatThrownBy(() -> InputValues.parse(amount, submitted)).as(value.toString()).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(InputValues.parse(amount, Map.of("a", "-" + "9".repeat(37) + ".5"))).containsEntry("a", new BigDecimal("-" + "9".repeat(37) + ".5"));
        List<InputSpec> text = List.of(InputSpec.simple("t", InputType.TEXT, true, null));
        Map<String, Object> longText = Map.of("t", "x".repeat(10_001));
        assertThatThrownBy(() -> InputValues.parse(text, longText)).hasMessageContaining("at most 10,000 characters");
    }

    @Test
    void readsSourceSettings() {
        var settings = new SourceSettings(Map.of("SRC_A", "s", "SOURCE_CLIENT_ID", "id")::get);
        assertThat(settings.secret("SRC_A")).isEqualTo("s");
        assertThat(settings.clientId()).isEqualTo("id");
        assertThat(new SourceSettings(name -> " ").clientId()).isNull();
        assertThatThrownBy(() -> settings.secret("SRC_B")).isInstanceOf(StepException.class).hasMessage("The data source is not completely set up").asString().contains("SRC_B");
        assertThatThrownBy(() -> settings.secret(null)).isInstanceOf(StepException.class);
    }

    private static String source(String name, String environments, String type) {
        return "{\"name\":\"%s\",\"environments\":%s,\"type\":\"%s\",\"server\":\"s\",\"database\":\"d\"}".formatted(name, environments, type);
    }

    @Test
    void findsDataSourcesForTheRightEnvironmentOnly() {
        String text = "[" + source("sales", "[\"SANDBOX\"]", "SQLSERVER") + "," + source("files", "[\"SANDBOX\",\"LIVE\"]", "STORAGE") + "]";
        DataSources sources = new DataSources(() -> text);
        assertThat(sources.find("sales", "SANDBOX").usesManagedIdentity()).isTrue();
        assertThat(sources.find("files", "LIVE").type()).isEqualTo(SourceConnection.Type.STORAGE);
        assertThatThrownBy(() -> sources.find("sales", "LIVE")).hasMessage("The data source is not set up for production").asString().contains("sales");
        assertThat(new DataSources(() -> null).all()).isEmpty();
    }

    @Test
    void explainsWhatIsWrongWithTheDataSourcesSetting() {
        String sandbox = "[\"SANDBOX\"]";
        String good = source("a", sandbox, "STORAGE");
        Map<String, String> wrong = Map.of(
                "not json", "could not be read",
                "[" + good.replace("server", "sever") + "]", "could not be read",
                "[" + source("1 a", sandbox, "STORAGE") + "]", "needs a name",
                "[" + source("a", "[\"TEST\"]", "STORAGE") + "]", "needs environments",
                "[" + good.replace("\"s\"", "\"\"") + "]", "needs a server",
                "[" + good.replace("\"d\"", "null") + "]", "needs a database",
                "[" + good + "," + good + "]", "listed twice",
                "[" + good + "," + source("a", "[\"LIVE\"]", "SQLSERVER") + "]", "different type");
        wrong.forEach((text, message) -> {
            DataSources sources = new DataSources(() -> text);
            assertThatThrownBy(sources::all).as(text).isInstanceOf(StepException.class).hasMessage("The data sources are not set up correctly").asString().contains(message);
        });
    }
}
