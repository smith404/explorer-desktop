// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.dataset.Summary.Function;
import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.LimitResult;
import com.explorerdesktop.engine.model.LimitResult.Outcome;
import com.explorerdesktop.engine.model.LimitSpec;
import com.explorerdesktop.engine.model.LimitSpec.Rule;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Checks what is said about results that are within, close to and past a limit. */
class LimitTest {

    private static LimitSpec limit(String by, Rule rule, String limit, String warning) {
        return new LimitSpec("Cap", "a", by, Function.SUM, "loss", rule, new BigDecimal(limit), warning == null ? null : new BigDecimal(warning));
    }

    @ParameterizedTest
    @CsvSource({"AT_MOST,79,PASSED", "AT_MOST,80,WARNING", "AT_MOST,100,WARNING", "AT_MOST,100.01,BREACHED", "AT_LEAST,121,PASSED", "AT_LEAST,120.0,WARNING", "AT_LEAST,99.9,BREACHED"})
    void judgesOneValue(Rule rule, String value, Outcome expected) {
        LimitSpec limit = limit(null, rule, "100", rule == Rule.AT_MOST ? "80" : "120");
        assertThat(LimitResult.of(limit, List.of(List.of(new BigDecimal(value)))).outcome()).isEqualTo(expected);
    }

    @Test
    void judgesEachGroupAndShowsTheWorstFirst() {
        LimitResult result = LimitResult.of(limit("country", Rule.AT_MOST, "100", "90"), List.of(List.of("IT", 95), Arrays.asList(null, 300.5), List.of("ES", 1e2), List.of("FR", 101L)));
        assertThat(result.outcome()).isEqualTo(Outcome.BREACHED);
        assertThat(result.breaches()).isEqualTo(2);
        assertThat(result.warnings()).isEqualTo(2);
        assertThat(result.worst()).extracting(LimitResult.Value::group).containsExactly("(blank)", "FR", "ES", "IT");
        assertThat(result.worst()).extracting(LimitResult.Value::value).startsWith("300.5", "101", "100");
        assertThat(LimitResult.of(limit("country", Rule.AT_LEAST, "1", null), List.of(List.of("IT", 5), List.of("ES", 2))).worst().getFirst().group()).isEqualTo("ES");
    }

    @Test
    void neverPassesWhatItCouldNotJudge() {
        LimitSpec limit = limit("country", Rule.AT_MOST, "100", null);
        assertThat(LimitResult.of(limit, List.of()).outcome()).isEqualTo(Outcome.UNKNOWN);
        LimitResult partly = LimitResult.of(limit, List.of(List.of("IT", 5), Arrays.asList("ES", null), List.of("FR", "many")));
        assertThat(partly.outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(partly.problem()).isEqualTo("2 without a number");
        assertThat(LimitResult.of(limit, List.of(List.of("IT", 500), Arrays.asList("ES", null))).outcome()).isEqualTo(Outcome.BREACHED);
    }

    private static String problems(String limits) {
        return String.join("\n", DefinitionValidator.problems(ToolDefinition.fromJson("""
                {"schemaVersion":1,"retention":{"days":30},"steps":[{"id":"a","type":"SQL","connection":"db","code":"SELECT 1 loss"}],"limits":[%s]}""".formatted(limits))));
    }

    @Test
    void findsLimitsThatCannotWork() {
        String good = "{\"name\":\"Cap\",\"step\":\"a\",\"calculation\":\"SUM\",\"column\":\"loss\",\"rule\":\"AT_MOST\",\"limit\":100,\"warning\":90}";
        assertThat(problems(good)).isEmpty();
        assertThat(problems(good + "," + good)).contains("needs a name of its own");
        assertThat(problems(good.replace("\"a\"", "\"b\""))).contains("needs a step that has rows");
        assertThat(problems(good.replace("loss", ""))).contains("needs a calculation and a column");
        assertThat(problems(good.replace("90", "110"))).contains("warning that is past the limit");
        assertThat(problems("{\"name\":\"\",\"step\":\"a\"}")).contains("needs a name", "needs a rule and a number");
        assertThat(ToolDefinition.fromJson("{\"schemaVersion\":1}").limits()).isEmpty();
    }
}
