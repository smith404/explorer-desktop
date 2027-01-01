// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.security.ToolEditorOnly;
import com.explorerdesktop.api.security.Users;
import com.explorerdesktop.api.tools.TemplateService;
import com.explorerdesktop.api.tools.TemplateService.Template;
import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.documents.DocumentFormat;
import com.explorerdesktop.documents.StarterTemplate;
import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.TemplateUse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The Word and Excel files that a tool's documents are made from. */
@ToolEditorOnly
@RestController
@RequestMapping("/api/templates")
public class TemplateController {

    /** What can follow the name of a step besides a column. */
    private static final Set<String> HELPERS = Set.of("size", "first", "last");
    private final TemplateService templates;
    private final RunService runs;
    private final ResultService results;

    /**
     * A stored file.
     *
     * @param names the inputs and steps that it reads
     */
    public record Added(String id, DocumentFormat format, List<String> names) {
    }

    /**
     * A place in a template that is filled in.
     *
     * @param text what it reads, such as {@code totals.exposure}
     * @param problem what is wrong with it, or null
     */
    public record FieldView(String text, String place, String problem) {
    }

    /**
     * The tool that a template is for, which need not be saved.
     *
     * @param runId a test run that shows which columns the steps have
     */
    public record Tool(@NotNull ToolDefinition definition, @NotNull String stepId, UUID runId) {
    }

    public TemplateController(TemplateService templates, RunService runs, ResultService results) {
        this.templates = templates;
        this.runs = runs;
        this.results = results;
    }

    @PostMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Added add(@RequestBody byte[] data, Authentication user) {
        Template template = templates.add(data, Users.person(user));
        return new Added(template.id(), template.format(), template.fields().stream().map(f -> f.use().name()).distinct().toList());
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable String id) {
        return download(templates.get(id).format(), templates.data(id).orElseThrow(() -> new NoSuchElementException("Template not found")));
    }

    /** Every place that is filled in, and whether the tool has something for it. */
    @PostMapping("/{id}/fields")
    public List<FieldView> fields(@PathVariable String id, @Valid @RequestBody Tool tool, Authentication user) {
        StepSpec step = tool.definition().step(tool.stepId());
        Map<String, List<Column>> columns = columns(tool, step, user);
        return templates.get(id).fields().stream().map(f -> {
            Optional<String> problem = DefinitionValidator.problem(tool.definition(), step, f.use()).or(() -> missingColumn(f.use(), columns.get(f.use().name())));
            return new FieldView(text(f.use()), f.place(), problem.orElse(null));
        }).distinct().toList();
    }

    private static String text(TemplateUse use) {
        return use.name() + use.parts().stream().map(p -> "." + p).collect(Collectors.joining());
    }

    private static Optional<String> missingColumn(TemplateUse use, List<Column> columns) {
        if (columns == null || use.parts().isEmpty() || HELPERS.contains(use.parts().getFirst()) || columns.stream().anyMatch(c -> c.name().equals(use.parts().getFirst()))) {
            return Optional.empty();
        }
        return Optional.of("reads column '%s', but the last test gave: %s".formatted(use.parts().getFirst(), columns.stream().map(Column::name).collect(Collectors.joining(", "))));
    }

    /** A file with everything the document can show, to start from. */
    @PostMapping("/starter")
    public ResponseEntity<byte[]> starter(@Valid @RequestBody Tool tool, @RequestParam DocumentFormat format, @RequestParam(defaultValue = "Report") String title,
            Authentication user) {
        StepSpec step = tool.definition().step(tool.stepId());
        return download(format, StarterTemplate.make(format, title, tool.definition().inputs(), columns(tool, step, user)));
    }

    /** Only a run can tell which columns a query returns. */
    private Map<String, List<Column>> columns(Tool tool, StepSpec step, Authentication user) {
        Map<String, List<Column>> columns = new LinkedHashMap<>();
        if (tool.runId() != null) {
            runs.visible(tool.runId(), user);
            Set<String> finished = runs.stepsWithResults(tool.runId());
            step.dependsOn().stream().filter(finished::contains).forEach(id -> columns.put(id, results.columns(runs.resultPath(tool.runId(), id))));
        }
        return columns;
    }

    private static ResponseEntity<byte[]> download(DocumentFormat format, byte[] data) {
        return ResponseEntity.ok().header("Content-Disposition", "attachment").contentType(MediaType.parseMediaType(format.mediaType)).body(data);
    }
}
