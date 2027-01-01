// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.InputUse;
import com.explorerdesktop.engine.query.InputUses;
import com.explorerdesktop.engine.query.QueryShape;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReviewTest {

    private static List<InputUse> uses(StepType type, String code) {
        return InputUses.of(new ToolDefinition(1, List.of(), List.of(new StepSpec("s", "s", type, "db", code, null, List.of())), null, null));
    }

    private static InputUse use(String name, int line, boolean guarded, boolean compared) {
        return new InputUse("s", name, line, guarded, compared);
    }

    /** The last use in each query is the one that matters: is it safe when nothing is chosen, and does it take one value? */
    @ParameterizedTest
    @CsvSource(delimiter = '^', quoteCharacter = '~', textBlock = """
            WHERE c = {{ a }}                                                  ^ false ^ true
            WHERE c LIKE {{ a }}                                               ^ false ^ true
            WHERE c IN ({{ a }})                                               ^ false ^ false
            {% if a %} AND c IN ({{ a }}) {% endif %}                          ^ true  ^ false
            {% if a and b %} AND c = {{ a }} {% endif %}                       ^ true  ^ true
            {% if b or a %} AND c = {{ a }} {% endif %}                        ^ false ^ true
            {% if a > 5 %} AND c = {{ a }} {% endif %}                         ^ true  ^ true
            {% if a != nil %} AND c = {{ a }} {% endif %}                      ^ true  ^ true
            {% if a == nil %} AND c = {{ a }} {% endif %}                      ^ false ^ true
            {% if a != 5 %} AND c = {{ a }} {% endif %}                        ^ false ^ true
            {% unless a %} AND c = {{ a }} {% endunless %}                     ^ false ^ true
            {% unless a %} x {% else %} AND c = {{ a }} {% endunless %}        ^ true  ^ true
            {% if b %} x {% else %} AND c = {{ a }} {% endif %}                ^ false ^ true
            {% if b %} x {% elsif a %} AND c = {{ a }} {% endif %}             ^ true  ^ true
            {% for x in a %} AND c = {{ x.key }} {% endfor %}                  ^ true  ^ false
            {% assign x = a %} AND c = {{ x }}                                 ^ false ^ true
            SELECT {{ a | default: 5 }}                                        ^ true  ^ false
            SELECT {{ a.size }}                                                ^ true  ^ false
            SELECT {{ b | default: a }}                                        ^ true  ^ false
            """)
    void tellsWhetherAnEmptyChoiceIsSafe(String code, boolean guarded, boolean compared) {
        List<InputUse> uses = uses(StepType.SQL, code).stream().filter(u -> "a".equals(u.name())).toList();
        assertThat(uses).isNotEmpty();
        assertThat(uses.getLast()).isEqualTo(use("a", 1, guarded, compared));
    }

    @Test
    void findsChoicesInEveryKindOfStep() {
        assertThat(uses(StepType.DAX, "EVALUATE\nFILTER('T', 'T'[x] = {{ day }})")).containsExactly(use("day", 2, false, true));
        assertThat(uses(StepType.STORAGE, "in/day={{ day }}.csv")).containsExactly(use("day", 1, false, false));
        assertThat(uses(StepType.SCRIPT, "def x = 1\nemit(a: inputs.day, b: inputs['other'], c: inputs?.day)"))
                .containsExactly(use("day", 2, true, false), use("other", 2, true, false));
        assertThat(uses(StepType.LIST, "Countries")).isEmpty();
        assertThat(uses(StepType.SQL, "{% if")).isEmpty();
        String document = """
                {"schemaVersion":1,"retention":{"days":30},"steps":[{"id":"s","type":"DOCUMENT","code":"Report {{ day }}","layout":{"footer":"{{ who }}",
                  "blocks":[{"type":"FIGURES","figures":[{"label":"A","text":"{{ rows.size }}"}]}]}}]}""";
        assertThat(InputUses.of(ToolDefinition.fromJson(document))).containsExactly(use("day", 1, true, false), use("who", 0, true, false), use("rows", 0, true, false));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '^', quoteCharacter = '~', textBlock = """
            SELECT a FROM t WHERE AND b = 1                          ^ 'WHERE' is followed by 'AND'
            SELECT a FROM t WHERE                                    ^ The query ends after 'WHERE'
            SELECT a FROM t WHERE GROUP BY a                         ^ 'WHERE' is followed by 'GROUP'
            SELECT a FROM t WHERE a = 1 AND ORDER BY a               ^ 'AND' is followed by 'ORDER'
            SELECT a, FROM t                                         ^ ',' is followed by 'FROM'
            SELECT a FROM t WHERE a IN (1,2                          ^ A '(' is never closed
            SELECT a FROM t WHERE a = 1)                             ^ A closing ')' has nothing to close
            SELECT a FROM (SELECT b FROM u WHERE) AS t               ^ 'WHERE' is followed by ')'
            SELECT a FROM t WHERE (AND b = 1)                        ^ A bracket starts with 'AND'
            SELECT 'WHERE AND', [AND)] FROM t -- WHERE AND (         ^
            SELECT COUNT(*) FROM t WHERE a BETWEEN 1 AND 2 AND NOT EXISTS (SELECT 1 FROM u) GROUP BY a, b ORDER BY a DESC; ^
            WITH x AS (SELECT 1 AS a) SELECT * FROM x UNION ALL SELECT 2 ^
            """)
    void noticesQueriesThatDoNotReadProperly(String query, String problem) {
        assertThat(QueryShape.problem(query, false).orElse(null)).isEqualTo(problem);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '^', quoteCharacter = '~', textBlock = """
            EVALUATE FILTER('T', 'T'[a] = 1 && )                     ^ '&&' is followed by ')'
            EVALUATE FILTER('T', 'T'[a] IN {1, 2)                    ^ A closing ')' has nothing to close
            EVALUATE SUMMARIZECOLUMNS('T'[ORDER], "BY", CALCULATE([x], , 'T'[a] IN {1})) ORDER BY 'T'[ORDER] ^
            """)
    void readsDaxByItsOwnRules(String query, String problem) {
        assertThat(QueryShape.problem(query, true).orElse(null)).isEqualTo(problem);
    }
}
