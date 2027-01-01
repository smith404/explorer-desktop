// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.lists;

import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.runs.RunService;
import com.explorerdesktop.api.tools.ItemKind;
import com.explorerdesktop.api.tools.Stage;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.api.tools.ToolService.ToolSummary;
import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.ListSpec.Item;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.store.ListStore;
import com.explorerdesktop.engine.store.ListStore.LatestRun;
import com.explorerdesktop.engine.store.ListStore.Source;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** Serves the choices in shared lists, and loads them again in the background when they get old. */
@Service
public class ListService {

    private static final String ACTOR = "system";
    private static final int MINUTES_PER_HOUR = 60;
    /** How long to wait after a failure before trying again. */
    private static final int RETRY_MINUTES = 5;
    /** A load that has not finished by now is taken to be lost. */
    private static final int LOST_MINUTES = 5 * MINUTES_PER_HOUR;
    private final ListStore store;
    private final RunService runs;
    private final ToolService tools;

    /**
     * The choices in a list.
     *
     * @param loading newer choices are on their way
     * @param problem why the latest load failed, or null
     */
    public record Choices(List<Item> items, boolean loading, String problem) {
    }

    public ListService(ListStore store, RunService runs, ToolService tools) {
        this.store = store;
        this.runs = runs;
        this.tools = tools;
    }

    public Choices choices(String name, String environment) {
        return choices(name, environment, true);
    }

    private record State(Source source, Optional<LatestRun> loaded, boolean loading, boolean failed, boolean stale) {
    }

    /** False while newer values are on their way, or if they are due and could not be loaded. Asking also loads values that are due. */
    public boolean isCurrent(String name, String environment) {
        State state = state(name, environment, true);
        return !state.loading() && !state.stale();
    }

    /** @param mayLoad false for someone who may not run anything, and so gets the choices as they were last loaded */
    public Choices choices(String name, String environment, boolean mayLoad) {
        State state = state(name, environment, mayLoad);
        if (!state.source().isQuery()) {
            return new Choices(state.source().definition().list().items(), false, null);
        }
        List<Item> items = state.loaded().map(run -> store.items(state.source(), run)).orElse(List.of());
        return new Choices(items, state.loading(), state.failed() && !state.loading() ? "The list could not be loaded" : null);
    }

    private State state(String name, String environment, boolean mayLoad) {
        Source source = store.find(name, environment)
                .orElseThrow(() -> new NoSuchElementException("List '" + name + "' is not ready for " + environment));
        if (!source.isQuery()) {
            return new State(source, Optional.empty(), false, false, false);
        }
        Optional<LatestRun> loaded = store.latestRun(source, environment, true);
        Optional<LatestRun> latest = store.latestRun(source, environment, false);
        boolean failed = latest.filter(r -> "FAILED".equals(r.status()) || "CANCELLED".equals(r.status())).isPresent();
        boolean loading = latest.filter(r -> List.of("QUEUED", "RUNNING", "CANCELLING").contains(r.status()))
                .filter(r -> r.minutesAgo() < LOST_MINUTES).isPresent();
        boolean waiting = failed && latest.get().minutesAgo() < RETRY_MINUTES;
        boolean stale = isStale(source, loaded);
        if (mayLoad && !loading && !waiting && stale) {
            load(source, environment, latest.map(LatestRun::id).orElse(null));
            loading = true;
        }
        return new State(source, loaded, loading, failed, stale);
    }

    private static boolean isStale(Source source, Optional<LatestRun> loaded) {
        Integer hours = source.definition().list().refreshHours();
        return loaded.isEmpty() || (hours != null && loaded.get().minutesAgo() >= hours * MINUTES_PER_HOUR);
    }

    private void load(Source source, String environment, String newest) {
        UUID id = UUID.fromString(source.itemId());
        runs.load(id, tools.version(id, source.version()), environment, newest, new Person(ACTOR, ACTOR));
    }

    /** Loads a list as soon as it changes, so it is ready before anyone needs it. */
    public void promoted(ToolSummary item, Stage target) {
        if (item.kind() == ItemKind.LIST) {
            choices(item.name(), target.environment());
        }
    }

    /** Checks the submitted values, including that every choice is in its list. */
    public void check(ToolDefinition definition, Map<String, ?> submitted, String environment) {
        Map<String, Object> values = InputValues.parse(definition.inputs(), submitted);
        Map<String, Map<String, Item>> lists = definition.listNames().stream()
                .collect(Collectors.toMap(Function.identity(), name -> ready(name, environment)));
        for (InputSpec input : definition.inputs()) {
            if (input.usesList()) {
                Map<String, Item> items = lists.get(input.list());
                List<String> groups = input.hasParent() ? many(values.get(input.parent())).toList() : List.of();
                many(values.get(input.name())).forEach(value -> requireChoice(input, value, items.get(value), groups));
            }
        }
    }

    private Map<String, Item> ready(String name, String environment) {
        Choices choices = choices(name, environment);
        if (choices.items().isEmpty()) {
            throw new ConflictException(choices.loading() ? "List '" + name + "' is still loading. Try again shortly."
                    : "List '" + name + "' has no values");
        }
        return choices.items().stream().collect(Collectors.toMap(Item::value, Function.identity(), (a, b) -> a));
    }

    private static Stream<String> many(Object value) {
        return value == null ? Stream.empty()
                : (value instanceof Collection<?> list ? list.stream() : Stream.of(value)).map(InputValues::text);
    }

    private static void requireChoice(InputSpec input, String value, Item item, List<String> groups) {
        if (item == null || (!groups.isEmpty() && !groups.contains(item.group()))) {
            throw new IllegalArgumentException("'%s' is not one of the choices for '%s'".formatted(value, input.name()));
        }
    }
}
