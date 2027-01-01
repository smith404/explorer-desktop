// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.tools.TemplateService;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.InputUse;
import com.explorerdesktop.engine.query.InputUses;
import com.explorerdesktop.engine.query.QueryShape;
import com.explorerdesktop.engine.query.QueryTable;
import com.explorerdesktop.engine.query.StepQuery;
import com.explorerdesktop.engine.step.ScriptInputs;
import com.explorerdesktop.engine.step.StepException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** Checks a tool while it is being built, without running anything or reading any data source. */
@Service
public class ReviewService {

    /** Enough to read. A query that holds an earlier result can be very long. */
    private static final int MAX_SHOWN = 20_000;
    private static final Set<StepType> ASKING = Set.of(StepType.SQL, StepType.DAX, StepType.STORAGE);
    private final RunService runs;
    private final ResultService results;
    private final ToolService tools;
    private final TemplateService templates;

    /**
     * What a step would send to its data source.
     *
     * @param problem what is wrong with it. There can still be a query to look at
     * @param waiting true if it cannot be made until earlier steps have run
     */
    public record StepReview(String stepId, String query, String problem, boolean waiting) {
    }

    /**
     * What one set of choices leads to.
     *
     * @param problem why the choices themselves cannot be used
     * @param inputs what a script receives
     */
    public record CaseReview(String problem, Map<String, Object> inputs, List<StepReview> steps) {
    }

    /**
     * What was found out about a tool.
     *
     * @param problems what stops the tool from being promoted
     * @param uses where each choice is used
     */
    public record Review(List<String> problems, List<InputUse> uses, List<CaseReview> cases) {
    }

    public ReviewService(RunService runs, ResultService results, ToolService tools, TemplateService templates) {
        this.runs = runs;
        this.results = results;
        this.tools = tools;
        this.templates = templates;
    }

    /** @param run supplies the results of earlier steps, if there is one */
    public Review review(ToolDefinition tool, List<Map<String, Object>> cases, UUID run) {
        Set<String> ready = run == null ? Set.of() : runs.stepsWithResults(run);
        Map<String, QueryTable> read = new HashMap<>();
        Function<String, QueryTable> earlier = id -> read.computeIfAbsent(id, step -> results.table(runs.resultPath(run, step), step));
        return new Review(tools.problems(tool, "SANDBOX"), uses(tool), cases.stream().map(c -> review(tool, c, ready, earlier)).toList());
    }

    /** Where choices are used, including in Word and Excel templates, which only this server can read. */
    private List<InputUse> uses(ToolDefinition tool) {
        Stream<InputUse> inTemplates = tool.steps().stream().filter(s -> s.template() != null)
                .flatMap(s -> templates.find(s.template().id()).stream().flatMap(t -> t.fields().stream())
                        .map(f -> new InputUse(s.id(), f.use().name(), 0, true, false)));
        return Stream.concat(InputUses.of(tool).stream(), inTemplates).distinct().toList();
    }

    private static CaseReview review(ToolDefinition tool, Map<String, Object> choices, Set<String> ready, Function<String, QueryTable> earlier) {
        Map<String, Object> inputs;
        try {
            inputs = InputValues.parse(tool.inputs(), choices);
        } catch (IllegalArgumentException e) {
            return new CaseReview(e.getMessage(), Map.of(), List.of());
        }
        return new CaseReview(null, ScriptInputs.of(inputs), tool.steps().stream().filter(s -> s.type() != null && ASKING.contains(s.type()) && !s.code().isBlank())
                .map(s -> review(s, inputs, ready, earlier)).toList());
    }

    private static StepReview review(StepSpec step, Map<String, Object> inputs, Set<String> ready, Function<String, QueryTable> earlier) {
        try {
            List<String> missing = StepQuery.stepsRead(step).stream().filter(id -> !ready.contains(id)).toList();
            if (!missing.isEmpty()) {
                return new StepReview(step.id(), null, "This reads the result of '" + String.join("' and '", missing) + "'. Test the tool once to see it", true);
            }
            String query = StepQuery.readable(step, StepQuery.values(step, inputs, earlier));
            String problem = step.type() == StepType.STORAGE ? null : QueryShape.problem(query, step.type() == StepType.DAX).orElse(null);
            return new StepReview(step.id(), query.length() > MAX_SHOWN ? query.substring(0, MAX_SHOWN) + "…" : query, problem, false);
        } catch (IllegalArgumentException | StepException e) {
            return new StepReview(step.id(), null, e.getMessage(), false);
        }
    }

    /** The result of a step in an earlier run. */
    QueryTable earlier(UUID run, String step) {
        if (run == null || runs.steps(run).stream().noneMatch(s -> s.stepId().equals(step) && "SUCCEEDED".equals(s.status()))) {
            throw new IllegalArgumentException("This query reads the result of '" + step + "'. Run a test first to see it");
        }
        return results.table(runs.resultPath(run, step), step);
    }
}
