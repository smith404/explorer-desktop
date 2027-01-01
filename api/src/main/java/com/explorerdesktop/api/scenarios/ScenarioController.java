// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.scenarios;

import com.explorerdesktop.api.scenarios.ScenarioService.Content;
import com.explorerdesktop.api.scenarios.ScenarioService.Scenario;
import com.explorerdesktop.api.security.RunnerOnly;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Named choices for tools. */
@RestController
@RunnerOnly
public class ScenarioController {

    private final ScenarioService scenarios;

    /** @param schedule when it runs by itself, or null */
    public record Edit(@NotBlank @Size(max = 100) String name, @NotNull Map<String, Object> inputs, boolean shared, @Valid Schedule schedule) {

        Content content() {
            return new Content(name.trim(), inputs, shared, schedule);
        }
    }

    /** Identifier of a new scenario. */
    public record Created(UUID id) {
    }

    public ScenarioController(ScenarioService scenarios) {
        this.scenarios = scenarios;
    }

    @GetMapping("/api/tools/{tool}/scenarios")
    public List<Scenario> list(@PathVariable UUID tool, Authentication user) {
        return scenarios.list(tool, user);
    }

    @PostMapping("/api/tools/{tool}/scenarios")
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@PathVariable UUID tool, @Valid @RequestBody Edit scenario, Authentication user) {
        return new Created(scenarios.create(tool, scenario.content(), user));
    }

    @PutMapping("/api/scenarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(@PathVariable UUID id, @Valid @RequestBody Edit scenario, Authentication user) {
        scenarios.change(id, scenario.content(), user);
    }

    @DeleteMapping("/api/scenarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, Authentication user) {
        scenarios.delete(id, user);
    }
}
