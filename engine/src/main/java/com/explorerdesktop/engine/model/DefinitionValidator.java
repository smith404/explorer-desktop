// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import com.explorerdesktop.engine.query.QueryParameters;
import com.explorerdesktop.engine.query.QueryTemplate;
import com.explorerdesktop.engine.query.TemplateUse;
import com.explorerdesktop.engine.query.TextTemplate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Finds the problems that would stop a tool from running. */
public final class DefinitionValidator {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z]\\w{0,39}");

    private static final int MAX_LIMITS = 50;
    /** A year. */
    private static final int MAX_REFRESH_HOURS = 8_784;
    private static final int MAX_LIMIT_NAME = 100;

    private DefinitionValidator() {
    }

    public static List<String> problems(ToolDefinition tool) {
        List<String> problems = new ArrayList<>();
        if (tool.schemaVersion() != ToolDefinition.CURRENT_SCHEMA) {
            problems.add("Unsupported schemaVersion: " + tool.schemaVersion());
        }
        Map<String, InputSpec> inputs = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (InputSpec input : tool.inputs()) {
            checkName("Input", input.name(), names, problems);
            inputs.putIfAbsent(input.name(), input);
        }
        Set<String> ids = new HashSet<>();
        tool.steps().forEach(step -> checkName("Step", step.id(), ids, problems));
        if (tool.inputs().stream().anyMatch(i -> i.name() == null) || tool.steps().stream().anyMatch(s -> s.id() == null)) {
            return problems;
        }
        tool.inputs().forEach(input -> checkInput(input, inputs, problems));
        if (tool.list() != null) {
            checkList(tool, problems);
        } else {
            if (tool.steps().isEmpty()) {
                problems.add("Add at least one step");
            }
            checkRetention(tool.retention(), problems);
        }
        tool.steps().forEach(step -> checkStep(tool, step, ids, inputs, problems));
        checkLimits(tool, problems);
        if (tool.page() != null) {
            new PageValidator(tool, problems).check();
        }
        if (problems.isEmpty()) {
            checkLoops(tool, problems);
        }
        return problems;
    }

    private static void checkRetention(RetentionSpec retention, List<String> problems) {
        if (retention == null || retention.days() == null || retention.days() < 1 || retention.days() > RetentionSpec.MAX_DAYS) {
            problems.add("Say how long results are kept, from 1 to %,d days".formatted(RetentionSpec.MAX_DAYS));
        }
    }

    private static void checkLimits(ToolDefinition tool, List<String> problems) {
        if (tool.limits().size() > MAX_LIMITS) {
            problems.add("A tool can have at most %d limits".formatted(MAX_LIMITS));
        }
        Set<String> names = new HashSet<>();
        for (LimitSpec limit : tool.limits()) {
            String label = "Limit '" + limit.name() + "' ";
            if (isBlank(limit.name()) || limit.name().length() > MAX_LIMIT_NAME || !names.add(limit.name())) {
                problems.add(label + "needs a name of its own with at most " + MAX_LIMIT_NAME + " characters");
            }
            if (tool.steps().stream().noneMatch(s -> s.id().equals(limit.step()) && s.type() != StepType.DOCUMENT)) {
                problems.add(label + "needs a step that has rows");
            }
            if (isBlank(limit.column()) || limit.calculation() == null) {
                problems.add(label + "needs a calculation and a column");
            }
            if (limit.rule() == null || limit.limit() == null) {
                problems.add(label + "needs a rule and a number");
            } else if (tooLong(limit.limit()) || tooLong(limit.warning())) {
                problems.add(label + "has a number with too many digits");
            } else if (limit.warning() != null && !limit.allows(limit.warning())) {
                problems.add(label + "has a warning that is past the limit");
            }
        }
    }

    private static void checkList(ToolDefinition tool, List<String> problems) {
        ListSpec list = tool.list();
        if (!tool.inputs().isEmpty()) {
            problems.add("A list cannot have inputs");
        }
        if (tool.steps().isEmpty() == list.items().isEmpty()) {
            problems.add("Give the list either values or a query");
        } else if (list.items().isEmpty() && isBlank(list.valueColumn())) {
            problems.add("Choose the column that holds the list's values");
        }
        if (list.refreshHours() != null && (list.refreshHours() < 1 || list.refreshHours() > MAX_REFRESH_HOURS)) {
            problems.add("Load the list again after 1 to %,d hours, or leave that empty".formatted(MAX_REFRESH_HOURS));
        }
        if (list.items().size() > InputValues.MAX_VALUES) {
            problems.add("A list can have at most %,d values".formatted(InputValues.MAX_VALUES));
        }
        Set<String> values = new HashSet<>();
        for (ListSpec.Item item : list.items()) {
            if (isBlank(item.value()) || !values.add(item.value())) {
                problems.add("List value '" + item.value() + "' is blank or repeated");
            }
        }
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static void checkName(String kind, String name, Set<String> used, List<String> problems) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            problems.add(kind + " name '" + name + "' must start with a letter and use only letters, digits and _");
        } else if (!used.add(name)) {
            problems.add(kind + " name '" + name + "' is used twice");
        }
    }

    private static void checkInput(InputSpec input, Map<String, InputSpec> inputs, List<String> problems) {
        String label = "Input '" + input.name() + "' ";
        if (input.type() == null) {
            problems.add(label + "needs a type");
            return;
        }
        if (input.type() == InputType.TABLE) {
            checkTable(input, label, inputs, problems);
            return;
        }
        if (input.type() == InputType.BOOLEAN && (input.multiple() || input.usesList())) {
            problems.add(label + "can only be yes or no");
        }
        InputSpec parent = inputs.get(input.parent());
        if (input.hasParent() && (parent == null || parent == input || !parent.usesList() || !input.usesList())) {
            problems.add(label + "can only be narrowed by another input that uses a list");
        }
        checkDefault(input, problems);
    }

    private static boolean tooLong(BigDecimal number) {
        return number != null && !InputValues.fits(number);
    }

    private static void checkDefault(InputSpec input, List<String> problems) {
        if (tooLong(input.min()) || tooLong(input.max())) {
            problems.add("Input '" + input.name() + "' has a lowest or highest value with too many digits");
        } else if (!isBlank(input.defaultValue())) {
            try {
                InputValues.parse(List.of(input), Map.of());
            } catch (IllegalArgumentException e) {
                problems.add(e.getMessage());
            }
        }
    }

    private static void checkTable(InputSpec input, String label, Map<String, InputSpec> inputs, List<String> problems) {
        InputSpec parent = inputs.get(input.parent());
        if (parent == null || !parent.multiple()) {
            problems.add(label + "needs an input with several values to supply its rows");
        }
        if (input.columns().isEmpty()) {
            problems.add(label + "needs at least one column");
        }
        Set<String> names = new HashSet<>(Set.of(TableValue.KEY));
        for (InputSpec.TableColumn column : input.columns()) {
            checkName(label + "column", column.name(), names, problems);
            if (column.type() == null || column.type() == InputType.TABLE) {
                problems.add(label + "column '" + column.name() + "' needs a simple type");
            } else {
                checkDefault(column.asInput(), problems);
            }
        }
    }

    private static void checkStep(ToolDefinition tool, StepSpec step, Set<String> ids, Map<String, InputSpec> inputs, List<String> problems) {
        String label = "Step '" + step.id() + "' ";
        if (step.type() == null) {
            problems.add(label + "needs a type");
            return;
        }
        if (step.code().isBlank()) {
            problems.add(label + "has no " + missing(step.type()));
        }
        if (step.type().needsConnection() && isBlank(step.connection())) {
            problems.add(label + "needs a data source");
        }
        if (step.type() == StepType.STORAGE && step.format() == null) {
            problems.add(label + "needs a file format");
        }
        step.dependsOn().stream().filter(d -> !ids.contains(d))
                .forEach(d -> problems.add(label + "depends on unknown step '" + d + "'"));
        tool.steps().stream().filter(s -> s.type() == StepType.DOCUMENT && step.dependsOn().contains(s.id()))
                .forEach(s -> problems.add(label + "comes after '" + s.id() + "', which makes a document and has no rows to pass on"));
        if (step.type() == StepType.DOCUMENT) {
            boolean hasTemplate = step.template() != null && !isBlank(step.template().id());
            if (hasTemplate == (step.layout() != null)) {
                problems.add(label + (hasTemplate ? "has both a template and a PDF layout. Keep one of them" : "needs a Word or Excel template, or a PDF layout"));
            }
            if (tool.list() != null) {
                problems.add(label + "makes a document, which a list cannot use");
            }
        }
        try {
            if (step.type() == StepType.SQL || step.type() == StepType.DAX) {
                QueryParameters.check(step.code(), step.type() == StepType.DAX);
                checkUses(step, QueryTemplate.parse(step.code()).uses(), ids, inputs, label, problems);
            }
            if (step.type() == StepType.STORAGE || step.type() == StepType.DOCUMENT) {
                checkUses(step, TextTemplate.parse(step.code()).uses(), ids, inputs, label, problems);
                if (step.layout() != null) {
                    new LayoutValidator(tool, step, problems).check();
                }
            }
        } catch (IllegalArgumentException e) {
            problems.add(label + "has a problem. " + e.getMessage());
        }
    }

    private static void checkUses(StepSpec step, List<TemplateUse> uses, Set<String> ids, Map<String, InputSpec> inputs, String label, List<String> problems) {
        uses.stream().distinct().forEach(use -> checkUse(step, use, ids, inputs).ifPresent(p -> problems.add(label + p + " (line " + use.line() + ")")));
    }

    /** What is wrong with something that the template of a document reads, if anything. */
    public static Optional<String> problem(ToolDefinition tool, StepSpec step, TemplateUse use) {
        Map<String, InputSpec> inputs = new HashMap<>();
        tool.inputs().forEach(i -> inputs.put(i.name(), i));
        return checkUse(step, use, tool.steps().stream().map(StepSpec::id).collect(Collectors.toSet()), inputs);
    }

    /** Checks one thing that a template reads. */
    private static Optional<String> checkUse(StepSpec step, TemplateUse use, Set<String> ids, Map<String, InputSpec> inputs) {
        InputSpec input = inputs.get(use.name());
        boolean linked = step.dependsOn().contains(use.name());
        if (input != null && linked) {
            return Optional.of("reads '" + use.name() + "', which is both an input and a step. Rename one of them");
        }
        if (input == null) {
            if (linked) {
                return Optional.empty();
            }
            return Optional.of(ids.contains(use.name()) ? "reads step '" + use.name() + "' but is not linked to it"
                    : "uses '" + use.name() + "', which is not an input or a step");
        }
        if (use.asName() && !choosesNames(input, use.parts(), inputs)) {
            return Optional.of("uses input '" + use.name() + "' as the name of a column or table, so that input must use a shared list");
        }
        return Optional.empty();
    }

    /** Names must come from a list that an admin wrote, so users cannot ask for columns they were not offered. */
    private static boolean choosesNames(InputSpec input, List<String> parts, Map<String, InputSpec> inputs) {
        if (input.type() == InputType.TABLE) {
            InputSpec keys = inputs.get(input.parent());
            return keys != null && keys.usesList() && parts.contains(TableValue.KEY);
        }
        return input.usesList();
    }

    private static String missing(StepType type) {
        return switch (type) {
            case STORAGE -> "file path";
            case LIST -> "list";
            case DOCUMENT -> "file name";
            default -> "code";
        };
    }

    private static void checkLoops(ToolDefinition tool, List<String> problems) {
        try {
            tool.waves();
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        }
    }
}
