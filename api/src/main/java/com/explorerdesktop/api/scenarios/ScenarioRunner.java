// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.scenarios;

import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.lists.ListService;
import com.explorerdesktop.api.runs.RunService;
import com.explorerdesktop.api.scenarios.ScenarioService.Due;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Starts scenarios when they are due. Several servers can do this at once, because only one of them can take each scenario. */
@Component
public class ScenarioRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ScenarioRunner.class);
    /** Starting takes seconds. After this time a scenario is due again, in case this server stopped in between. */
    private static final Duration HOLD = Duration.ofMinutes(10);
    private static final Duration SHORTEST_WAIT = Duration.ofMinutes(2);
    private static final Duration LONGEST_WAIT = Duration.ofMinutes(30);
    /** Longer than a list can take to load. */
    private static final Duration GIVE_UP = Duration.ofHours(6);
    private final ScenarioService scenarios;
    private final ToolService tools;
    private final ListService lists;
    private final RunService runs;
    private final JsonMapper json;

    public ScenarioRunner(ScenarioService scenarios, ToolService tools, ListService lists, RunService runs, JsonMapper json) {
        this.scenarios = scenarios;
        this.tools = tools;
        this.lists = lists;
        this.runs = runs;
        this.json = json;
    }

    @Scheduled(fixedDelay = 30, initialDelay = 30, timeUnit = TimeUnit.SECONDS)
    public void startDue() {
        for (Due due : scenarios.due()) {
            try {
                // The database keeps milliseconds, and this time must be found again.
                Instant held = Instant.now().plus(HOLD).truncatedTo(ChronoUnit.SECONDS);
                if (scenarios.take(due, held)) {
                    attempt(due, held);
                }
            } catch (RuntimeException e) {
                LOG.warn("Scenario {} is tried again in {} minutes", due.id(), HOLD.toMinutes(), e);
            }
        }
    }

    private void attempt(Due due, Instant held) {
        Schedule schedule = json.readValue(due.schedule(), Schedule.class);
        String problem;
        try {
            problem = start(due, schedule);
        } catch (IllegalArgumentException | ConflictException | NoSuchElementException e) {
            // Trying again would not help.
            scenarios.finished(due, held, schedule.next(Instant.now()), "It could not be started: " + e.getMessage());
            return;
        } catch (RuntimeException e) {
            LOG.warn("Scenario {} could not be started", due.id(), e);
            problem = "It could not be started";
        }
        Instant now = Instant.now();
        Duration waited = due.waitingSince() == null ? Duration.ZERO : Duration.between(due.waitingSince().toInstant(ZoneOffset.UTC), now);
        if (problem == null || waited.compareTo(GIVE_UP) > 0) {
            scenarios.finished(due, held, schedule.next(now), problem);
        } else {
            // Waits longer each time, so that a long fault does not leave a long trail of failed runs.
            scenarios.postpone(due, held, now.plus(Collections.min(List.of(LONGEST_WAIT, Collections.max(List.of(SHORTEST_WAIT, waited.dividedBy(2)))))));
        }
    }

    /** Returns null if it was started, or why it has to wait. */
    private String start(Due due, Schedule schedule) {
        ToolService.Version live = tools.live(due.itemId());
        String environment = live.stage().environment();
        ToolDefinition tool = live.definition();
        // The latest date should be the latest, so old values are never used. Asking also loads the lists again.
        List<String> old = tool.listNames().stream().filter(name -> !lists.isCurrent(name, environment)).toList();
        if (!old.isEmpty()) {
            return "It was not started, because the newest values could not be loaded for: " + String.join(", ", old);
        }
        Map<String, Object> chosen = json.readValue(due.inputs(), new TypeReference<Map<String, Object>>() { });
        Map<String, Object> values = StartingValues.fill(tool.inputs(), chosen, name -> lists.choices(name, environment).items());
        lists.check(tool, values, environment);
        runs.start(due.itemId(), live, environment, values, new RunService.Options(false, due.name(), Boolean.TRUE.equals(schedule.privateRuns())), new Person(due.ownerId(), due.owner()));
        return null;
    }
}
