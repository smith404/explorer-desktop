// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.scenarios;

import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.InputType;
import com.explorerdesktop.engine.model.ListSpec.Item;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Works out the choices of a scenario as the page does, for a run that nobody watches. */
final class StartingValues {

    private final List<InputSpec> inputs;
    private final Function<String, List<Item>> lists;
    private final Map<String, Object> values;

    private StartingValues(List<InputSpec> inputs, Map<String, Object> chosen, Function<String, List<Item>> lists) {
        this.inputs = inputs;
        this.lists = lists;
        this.values = new LinkedHashMap<>(chosen);
        this.values.keySet().removeIf(name -> inputs.stream().noneMatch(i -> i.name().equals(name)));
    }

    /**
     * Adds what a scenario leaves out, such as the latest date in a list. Plain default values are left to the run itself.
     *
     * @param chosen choices that the scenario stores; any that the tool no longer has are dropped
     */
    static Map<String, Object> fill(List<InputSpec> inputs, Map<String, Object> chosen, Function<String, List<Item>> lists) {
        StartingValues filled = new StartingValues(inputs, chosen, lists);
        inputs.forEach(input -> filled.fill(input, inputs.size()));
        return filled.values;
    }

    /** @param depth stops inputs that narrow each other from going round for ever */
    private void fill(InputSpec input, int depth) {
        boolean starts = input.usesList() && input.initial() != null && input.type() != InputType.TABLE && (input.defaultValue() == null || input.defaultValue().isBlank());
        if (!starts || values.containsKey(input.name()) || depth == 0) {
            return;
        }
        inputs.stream().filter(i -> i.name().equals(input.parent())).forEach(parent -> fill(parent, depth - 1));
        Object parent = values.get(input.parent());
        List<?> groups = parent instanceof Collection<?> many ? List.copyOf(many) : parent == null || parent.toString().isEmpty() ? List.of() : List.of(parent.toString());
        List<String> allowed = lists.apply(input.list()).stream().filter(i -> groups.isEmpty() || groups.contains(i.group())).map(Item::value).toList();
        List<String> first = switch (input.initial()) {
            case ALL -> allowed;
            case FIRST -> allowed.stream().limit(1).toList();
            case LATEST -> allowed.stream().max(String::compareTo).stream().toList();
        };
        if (!first.isEmpty()) {
            values.put(input.name(), input.multiple() ? first : first.getFirst());
        }
    }
}
