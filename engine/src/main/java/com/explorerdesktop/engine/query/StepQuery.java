// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Brings together what a step's query, path or document can use: the inputs, and the results of the steps it is linked to. */
public final class StepQuery {

    private StepQuery() {
    }

    /** The linked steps whose results a query, path or document reads. The others only have to finish first. */
    public static List<String> stepsRead(StepSpec step) {
        if (step.type() == StepType.DOCUMENT) {
            return step.dependsOn();
        }
        List<TemplateUse> uses = switch (step.type()) {
            case SQL, DAX -> QueryTemplate.parse(step.code()).uses();
            case STORAGE -> TextTemplate.parse(step.code()).uses();
            case SCRIPT, LIST, DOCUMENT -> List.of();
        };
        List<String> used = uses.stream().map(TemplateUse::name).toList();
        return step.dependsOn().stream().filter(used::contains).toList();
    }

    /** @param results reads the result of a step */
    public static Map<String, Object> values(StepSpec step, Map<String, Object> inputs, Function<String, QueryTable> results) {
        Map<String, Object> values = new HashMap<>(inputs);
        stepsRead(step).forEach(id -> values.put(id, results.apply(id)));
        return values;
    }

    /** Everything that is sent to a data source: the query and its values. Two steps that send the same ask the same question. */
    public static List<Object> sent(StepSpec step, Map<String, Object> values) {
        return switch (step.type()) {
            case SQL -> {
                QueryParameters.PositionalSql query = QueryParameters.sql(step.code(), values);
                yield List.of(query.sql(), query.values().stream().map(StepQuery::typed).toList());
            }
            case DAX -> {
                QueryParameters.NamedDax query = QueryParameters.dax(step.code(), values);
                yield List.of(query.dax(), query.values().entrySet().stream().map(v -> v.getKey() + "=" + typed(v.getValue())).toList());
            }
            case STORAGE -> List.of(QueryParameters.path(step.code(), values), String.valueOf(step.format()));
            case SCRIPT, LIST, DOCUMENT -> List.of();
        };
    }

    /** The number 1 and the text "1" can give different results. */
    private static String typed(Object value) {
        return value == null ? "" : value.getClass().getSimpleName() + ":" + value;
    }

    /** The query as a person would type it, or the path of a file. Null for steps that send nothing to a data source. */
    public static String readable(StepSpec step, Map<String, Object> values) {
        return switch (step.type()) {
            case SQL -> QueryParameters.sql(step.code(), values).readable();
            case DAX -> QueryParameters.dax(step.code(), values).readable();
            case STORAGE -> QueryParameters.path(step.code(), values);
            case SCRIPT, LIST, DOCUMENT -> null;
        };
    }
}
