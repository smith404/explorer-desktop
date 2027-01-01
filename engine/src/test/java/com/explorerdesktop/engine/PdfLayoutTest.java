// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PdfLayoutTest {

    private static final String TOOL = """
            {"schemaVersion":1,"retention":{"days":30},"steps":[{"id":"rows","type":"SQL","connection":"db","code":"SELECT 1"},{"id":"other","type":"SQL","connection":"db","code":"SELECT 1"},
            {"id":"pdf","type":"DOCUMENT","code":"Report","dependsOn":["rows"]%s}]}""";

    private static List<String> problems(String rest) {
        return DefinitionValidator.problems(ToolDefinition.fromJson(TOOL.formatted(rest)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            {"blocks":[]}                                                                          | The layout is empty
            {"blocks":[{"type":"TEXT","text":" "}]}                                                | Part 1 (text) has no text
            {"blocks":[{"text":"x"}]}                                                              | Part 1 needs a type
            {"header":"{{ nope }}","blocks":[{"type":"PAGE_BREAK"}]}                               | The header uses 'nope', which is not an input or a step
            {"footer":"{% if %}","blocks":[{"type":"PAGE_BREAK"}]}                                 | The footer has a wrong tag
            {"blocks":[{"type":"TABLE"}]}                                                          | Part 1 (table) needs a step to show
            {"blocks":[{"type":"TABLE","step":"other"}]}                                           | Part 1 (table) shows step 'other' but is not linked to it
            {"blocks":[{"type":"TABLE","step":"rows","columns":[{"name":""}]}]}                    | Part 1 (table) has a column without a name
            {"blocks":[{"type":"CHART","step":"rows"}]}                                            | Part 1 (chart) needs a column along the axis
            {"blocks":[{"type":"CHART","step":"rows","chart":{"x":"a","y":[1,2,3,4,5,6,7,8,9]}}]}  | Part 1 (chart) can show at most 8 columns
            {"blocks":[{"type":"FIGURES"}]}                                                        | Part 1 (key figures) needs between 1 and 12 figures
            {"blocks":[{"type":"FIGURES","figures":[{"label":"A","text":"{{ gone.x }}"}]}]}        | Part 1 (key figures) uses 'gone'
            """)
    void saysWhatIsWrongWithALayout(String layout, String problem) {
        assertThat(problems(",\"layout\":" + layout)).singleElement().asString().contains("Step 'pdf': ").contains(problem);
    }

    @Test
    void acceptsALayoutOrATemplateButNotBoth() {
        String layout = """
                ,"layout":{"paper":"LETTER","blocks":[{"type":"TEXT","text":"{{ rows.a | sum }}"},{"type":"TABLE","step":"rows"},{"type":"CHART","step":"rows","chart":{"x":"a","y":["b"]}}]}""";
        assertThat(problems(layout)).isEmpty();
        assertThat(problems("")).singleElement().asString().contains("needs a Word or Excel template, or a PDF layout");
        assertThat(problems(layout + ",\"template\":{\"id\":\"x\",\"name\":\"x.docx\"}")).singleElement().asString().contains("has both");
        ToolDefinition tool = ToolDefinition.fromJson(TOOL.formatted(layout));
        assertThat(ToolDefinition.fromJson(tool.toJson())).isEqualTo(tool);
    }

    @Test
    void limitsTheNumberOfParts() {
        assertThat(problems(",\"layout\":{\"blocks\":[" + "{\"type\":\"PAGE_BREAK\"},".repeat(200) + "{\"type\":\"PAGE_BREAK\"}]}")).singleElement().asString().contains("at most 200 parts");
    }
}
