// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The versioned document that describes a tool or a shared list.
 *
 * @param page the designed interface, or null to use a standard one
 * @param list present only for a shared list
 * @param limits what every run is checked against
 * @param privateRuns false if nobody may hide a run, such as when a limit could be breached. Otherwise they may
 * @param retention how long results are kept, which every tool has to say. Null for a shared list
 */
public record ToolDefinition(int schemaVersion, List<InputSpec> inputs, List<StepSpec> steps, PageSpec page, ListSpec list, List<LimitSpec> limits, Boolean privateRuns,
        RetentionSpec retention) {

    public static final int CURRENT_SCHEMA = 1;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    public ToolDefinition {
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        steps = steps == null ? List.of() : List.copyOf(steps);
        limits = limits == null ? List.of() : List.copyOf(limits);
    }

    /** A tool without limits, which keeps its results for the usual time. */
    public ToolDefinition(int schemaVersion, List<InputSpec> inputs, List<StepSpec> steps, PageSpec page, ListSpec list) {
        this(schemaVersion, inputs, steps, page, list, null, null, list == null ? RetentionSpec.USUAL : null);
    }

    public boolean allowsPrivateRuns() {
        return !Boolean.FALSE.equals(privateRuns);
    }

    /** Days that the results of a run are kept after it ends. Those of a test are never kept for longer than a test is useful. */
    public int daysKept(String environment) {
        if (retention == null || retention.days() == null) {
            return RetentionSpec.LIST_DAYS;
        }
        return isLive(environment) ? retention.days() : Math.min(retention.days(), RetentionSpec.TEST_DAYS);
    }

    /** True if nobody may change or delete the results of a run. Tests are left out, because a lock cannot be undone. */
    public boolean locksResults(String environment) {
        return retention != null && retention.locked() && isLive(environment);
    }

    private static boolean isLive(String environment) {
        return "LIVE".equals(environment);
    }

    public static ToolDefinition empty() {
        return new ToolDefinition(CURRENT_SCHEMA, List.of(), List.of(), null, null);
    }

    public static ToolDefinition emptyList() {
        return new ToolDefinition(CURRENT_SCHEMA, List.of(), List.of(), null, new ListSpec(null, null, null, null, null));
    }

    public static ToolDefinition fromJson(String json) {
        return JSON.readValue(json, ToolDefinition.class);
    }

    public String toJson() {
        return JSON.writeValueAsString(this);
    }

    /** Shared lists that the inputs and steps use. */
    public Set<String> listNames() {
        Set<String> names = new LinkedHashSet<>();
        inputs.stream().filter(InputSpec::usesList).forEach(i -> names.add(i.list()));
        steps.stream().filter(s -> s.type() == StepType.LIST && !s.code().isBlank()).forEach(s -> names.add(s.code()));
        return names;
    }

    public StepSpec step(String id) {
        return steps.stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown step: " + id));
    }

    /**
     * Groups step ids into waves. Steps in one wave can run at the same time.
     *
     * @throws IllegalArgumentException if the steps form a loop
     */
    public List<List<String>> waves() {
        Map<String, StepSpec> remaining = new HashMap<>();
        steps.forEach(s -> remaining.put(s.id(), s));
        List<List<String>> waves = new ArrayList<>();
        while (!remaining.isEmpty()) {
            List<String> ready = steps.stream().filter(s -> remaining.containsKey(s.id()))
                    .filter(s -> s.dependsOn().stream().noneMatch(remaining::containsKey))
                    .map(StepSpec::id).toList();
            if (ready.isEmpty()) {
                throw new IllegalArgumentException("Steps depend on each other in a loop");
            }
            ready.forEach(remaining::remove);
            waves.add(ready);
        }
        return waves;
    }
}
