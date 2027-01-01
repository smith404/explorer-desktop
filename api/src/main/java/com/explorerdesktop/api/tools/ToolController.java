// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.tools;

import com.explorerdesktop.api.lists.ListService;
import com.explorerdesktop.api.security.ResultReaderOnly;
import com.explorerdesktop.api.security.ToolEditorOnly;
import com.explorerdesktop.api.security.Users;
import com.explorerdesktop.api.tools.ToolService.ToolSummary;
import com.explorerdesktop.api.tools.ToolService.Version;
import com.explorerdesktop.api.tools.ToolService.VersionSummary;
import com.explorerdesktop.engine.model.ToolDefinition;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Tools and their versions. */
@RestController
@ResultReaderOnly
@RequestMapping("/api/tools")
public class ToolController {

    private final ToolService tools;
    private final ListService lists;

    /** A new tool. */
    public record NewTool(ItemKind kind, @NotBlank @Size(max = 100) String name, @NotNull @Size(max = 500) String description) {
    }

    /** Which version to copy into a new draft. */
    public record NewDraft(int from) {
    }

    /** An edited draft and the revision it was based on. */
    public record Edit(int revision, @NotNull ToolDefinition definition) {
    }

    /** Where to move a version. */
    public record Promotion(@NotNull Stage target) {
    }

    /** Result of saving a draft. */
    public record Saved(int revision, List<String> problems) {
    }

    /** Identifier of something new. */
    public record Created(UUID id) {
    }

    public ToolController(ToolService tools, ListService lists) {
        this.tools = tools;
        this.lists = lists;
    }

    @GetMapping
    public List<ToolSummary> list(@RequestParam(defaultValue = "TOOL") ItemKind kind, Authentication user) {
        return tools.list(kind, Users.mayEditTools(user));
    }

    @GetMapping("/{id}/form")
    public RunForm form(@PathVariable UUID id) {
        Version live = tools.live(id);
        return RunForm.of(tools.get(id), live.version(), live.stage().environment(), live.definition(), null);
    }

    @ToolEditorOnly
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Created create(@Valid @RequestBody NewTool tool, Authentication user) {
        return new Created(tools.create(tool.kind() == null ? ItemKind.TOOL : tool.kind(), tool.name().trim(), tool.description().trim(), Users.person(user)));
    }

    @ToolEditorOnly
    @GetMapping("/{id}")
    public ToolSummary get(@PathVariable UUID id) {
        return tools.get(id);
    }

    @ToolEditorOnly
    @GetMapping("/{id}/versions")
    public List<VersionSummary> versions(@PathVariable UUID id) {
        return tools.versions(id);
    }

    @ToolEditorOnly
    @GetMapping("/{id}/versions/{version}")
    public Version version(@PathVariable UUID id, @PathVariable int version) {
        return tools.version(id, version);
    }

    @ToolEditorOnly
    @PostMapping("/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public Version newDraft(@PathVariable UUID id, @RequestBody NewDraft draft, Authentication user) {
        return tools.version(id, tools.newDraft(id, draft.from(), Users.person(user)));
    }

    @ToolEditorOnly
    @PutMapping("/{id}/versions/{version}")
    public Saved save(@PathVariable UUID id, @PathVariable int version, @Valid @RequestBody Edit edit, Authentication user) {
        int revision = tools.save(id, version, edit.revision(), edit.definition(), Users.person(user));
        return new Saved(revision, tools.problems(edit.definition(), Stage.DRAFT.environment()));
    }

    @ToolEditorOnly
    @PostMapping("/{id}/versions/{version}/promotion")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void promote(@PathVariable UUID id, @PathVariable int version, @Valid @RequestBody Promotion promotion,
            Authentication user) {
        tools.promote(id, version, promotion.target(), Users.person(user));
        lists.promoted(tools.get(id), promotion.target());
    }

    @ToolEditorOnly
    @PostMapping("/{id}/versions/{version}/cancellation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id, @PathVariable int version, Authentication user) {
        tools.cancel(id, version, Users.person(user));
    }
}
