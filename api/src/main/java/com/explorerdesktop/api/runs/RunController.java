// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.lists.ListService;
import com.explorerdesktop.api.runs.ResultService.ResultPage;
import com.explorerdesktop.api.runs.ReviewService.Review;
import com.explorerdesktop.api.runs.RunNotes.Note;
import com.explorerdesktop.api.runs.RunService.RunSummary;
import com.explorerdesktop.api.runs.RunService.StepStatus;
import com.explorerdesktop.api.security.ResultReaderOnly;
import com.explorerdesktop.api.security.RunnerOnly;
import com.explorerdesktop.api.security.ToolEditorOnly;
import com.explorerdesktop.api.security.Users;
import com.explorerdesktop.api.tools.RunForm;
import com.explorerdesktop.api.tools.Stage;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.dataset.Comparison;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Filter;
import com.explorerdesktop.dataset.Summary;
import com.explorerdesktop.dataset.Summary.Measure;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.LimitResult;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.StepQuery;
import com.explorerdesktop.engine.step.StepException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Runs and their results. */
@RestController
@ResultReaderOnly
@RequestMapping("/api/runs")
public class RunController {

    private static final int MAX_RUNS = 200;
    private static final int MAX_WAITING = 20;
    private static final int MAX_PAGE = 500;
    private static final int MAX_GROUPS = 3;
    private static final int MAX_KEYS = 10;
    private static final int MAX_MEASURES = 10;
    private static final int MAX_FILTERS = 10;
    private static final int MAX_POINTS = 5_000;
    private final RunService runs;
    private final ResultService results;
    private final ToolService tools;
    private final ListService lists;
    private final ReviewService review;
    private final RunNotes notes;
    private final JsonMapper json;

    /**
     * Request to run a tool. Leave out {@code version} to run the live one.
     *
     * @param reuse true to use recent stored results for steps that have not changed
     * @param scenario name of the scenario that the choices come from, if any
     * @param privateRun true if nobody else may see it
     */
    public record NewRun(@NotNull UUID toolId, Integer version, @NotNull Map<String, Object> inputs, Boolean reuse, @Size(max = 100) String scenario, Boolean privateRun) {
    }

    /**
     * A run with its steps.
     *
     * @param documents those of the steps that make a document, which is downloaded and has no rows
     * @param unseen true if the user asked for this run and has not yet seen how it ended
     * @param limits how it did against each limit
     * @param canDecide true if the user may sign it off or send it back
     * @param mine true if the user asked for this run
     * @param canBePrivate true if the user may hide it from others
     * @param lockMissing true if the tool wants results that nobody can change, but the storage account is not set up for it
     */
    public record RunDetail(RunSummary run, List<StepStatus> steps, List<String> documents, boolean canCancel, boolean unseen, List<LimitResult> limits, boolean canDecide,
            boolean mine, boolean canBePrivate, boolean lockMissing) {
    }

    /** A query, or why there is none. */
    public record QueryText(String query, String problem) {
    }

    /** @param runId a run whose results stand in for those of earlier steps */
    public record PreviewRequest(@NotNull ToolDefinition definition, @NotNull String stepId, @NotNull Map<String, Object> inputs, UUID runId) {
    }

    /**
     * A tool to check. It need not be saved.
     *
     * @param cases sets of choices to try
     * @param runId a run whose results stand in for those of earlier steps
     */
    public record ReviewRequest(@NotNull ToolDefinition definition, @NotNull @Size(max = 6) List<Map<String, Object>> cases, UUID runId) {
    }

    /** Something to write beside a run. */
    public record NewNote(@NotNull RunNotes.Kind kind, @NotNull @Size(max = 4000) String body) {
    }

    /** Whether to hide a run from others. */
    public record Visibility(boolean privateRun) {
    }

    /** Identifier of a new run. */
    public record Started(UUID id) {
    }

    public RunController(RunService runs, ResultService results, ToolService tools, ListService lists, ReviewService review, RunNotes notes, JsonMapper json) {
        this.notes = notes;
        this.review = review;
        this.json = json;
        this.lists = lists;
        this.runs = runs;
        this.results = results;
        this.tools = tools;
    }

    @RunnerOnly
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Started start(@Valid @RequestBody NewRun request, Authentication user) {
        if (request.version() != null && !Users.mayEditTools(user)) {
            throw new AccessDeniedException("Only admins can choose a version");
        }
        ToolService.Version version = request.version() == null ? tools.live(request.toolId())
                : tools.version(request.toolId(), request.version());
        if (version.stage() == Stage.CANCELLED) {
            throw new ConflictException("This version was cancelled. Start a new version from it to run it");
        }
        String environment = version.stage().environment();
        lists.check(version.definition(), request.inputs(), environment);
        return new Started(runs.start(request.toolId(), version, environment, request.inputs(),
                new RunService.Options(Boolean.TRUE.equals(request.reuse()), request.scenario(), Boolean.TRUE.equals(request.privateRun())), Users.person(user)));
    }

    /** @param mine true for only the user's own runs */
    @GetMapping
    public List<RunSummary> list(@RequestParam(required = false) UUID toolId, @RequestParam(defaultValue = "false") boolean mine, Authentication user) {
        return runs.list(Users.person(user), mine, Users.mayEditTools(user), toolId, MAX_RUNS);
    }

    /** The user's own runs that are in progress or have news. */
    @GetMapping("/waiting")
    public List<RunSummary> waiting(Authentication user) {
        return runs.waitingFor(Users.person(user), Users.mayEditTools(user), MAX_WAITING);
    }

    /** The user's own newest results of a tool, or the run that is making them. */
    @GetMapping("/latest")
    public Optional<RunSummary> latest(@RequestParam UUID toolId, Authentication user) {
        return runs.latestOf(Users.person(user), toolId);
    }

    @PostMapping("/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void allSeen(Authentication user) {
        runs.markAllSeen(Users.person(user));
    }

    @PostMapping("/{id}/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void seen(@PathVariable UUID id, Authentication user) {
        runs.markSeen(id, Users.person(user));
    }

    @GetMapping("/{id}")
    public RunDetail get(@PathVariable UUID id, Authentication user) {
        RunSummary run = runs.visible(id, user);
        ToolDefinition tool = runs.definition(id);
        List<StepStatus> steps = runs.steps(id).stream().map(s -> Users.mayEditTools(user) ? s : s.withoutDetail()).toList();
        boolean active = "QUEUED".equals(run.status()) || "RUNNING".equals(run.status());
        boolean mine = Users.owns(user, run.ownerId());
        return new RunDetail(run, steps, RunForm.documents(tool), active && Users.canCancel(user, run.ownerId()),
                run.finishedAt() != null && run.seenAt() == null && mine, runs.limits(id), RunNotes.canDecide(run, user),
                mine, mine && Users.mayRun(user) && run.decision() == null && tool.allowsPrivateRuns(),
                run.finishedAt() != null && tool.locksResults(run.environment()) && !run.resultsLocked());
    }

    /** Hides the user's own run from others, or shows it again. */
    @RunnerOnly
    @PutMapping("/{id}/visibility")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setVisibility(@PathVariable UUID id, @Valid @RequestBody Visibility visibility, Authentication user) {
        RunSummary run = runs.visible(id, user);
        if (!Users.owns(user, run.ownerId())) {
            throw new AccessDeniedException("Only the person who asked for a run decides who sees it");
        }
        runs.setPrivate(run, visibility.privateRun(), Users.person(user));
    }

    @GetMapping("/{id}/notes")
    public List<Note> notes(@PathVariable UUID id, Authentication user) {
        runs.visible(id, user);
        return notes.of(id);
    }

    @RunnerOnly
    @PostMapping("/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public void write(@PathVariable UUID id, @Valid @RequestBody NewNote note, Authentication user) {
        notes.write(runs.visible(id, user), note.kind(), note.body().trim(), user);
    }

    /** The interface and inputs that a run used, to show it again as its user saw it. */
    @GetMapping("/{id}/form")
    public RunForm form(@PathVariable UUID id, Authentication user) {
        RunSummary run = runs.visible(id, user);
        return RunForm.of(tools.get(run.toolId()), run.version(), run.environment(), runs.definition(id), runs.inputs(run));
    }

    @RunnerOnly
    @PostMapping("/{id}/cancellation")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void cancel(@PathVariable UUID id, Authentication user) {
        if (!Users.canCancel(user, runs.visible(id, user).ownerId())) {
            throw new AccessDeniedException("You can only cancel your own runs");
        }
        runs.cancel(id, Users.person(user));
    }

    @GetMapping("/{id}/steps/{stepId}/rows")
    public ResultPage rows(@PathVariable UUID id, @PathVariable String stepId, @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "false") boolean descending, @RequestParam(required = false) String search,
            @RequestParam MultiValueMap<String, String> query, Authentication user) {
        runs.visible(id, user);
        if (offset < 0 || limit < 1 || limit > MAX_PAGE) {
            throw new IllegalArgumentException("Ask for between 1 and " + MAX_PAGE + " rows");
        }
        return results.page(runs.resultPath(id, stepId), new DatasetReader.Query(offset, limit, sort, descending, search, filters(query)));
    }

    /**
     * Calculates over a whole result, for charts and headline figures. Parameters are read as a map because Spring
     * would split a column name that contains a comma.
     */
    @GetMapping("/{id}/steps/{stepId}/summary")
    public ResultPage summary(@PathVariable UUID id, @PathVariable String stepId, @RequestParam MultiValueMap<String, String> query,
            Authentication user) {
        runs.visible(id, user);
        List<String> by = query.getOrDefault("by", List.of());
        List<Measure> measures = query.getOrDefault("measure", List.of()).stream().map(Measure::parse).toList();
        if (by.size() > MAX_GROUPS || measures.size() > MAX_MEASURES) {
            throw new IllegalArgumentException("Too many columns");
        }
        return results.summary(runs.resultPath(id, stepId), new Summary(by, measures, MAX_POINTS, filters(query)));
    }

    /** A result as a file, with the same search, filters and order as on the screen. */
    @GetMapping("/{id}/steps/{stepId}/export")
    public void export(@PathVariable UUID id, @PathVariable String stepId, @RequestParam ResultFile.Format format, @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "false") boolean descending, @RequestParam(required = false) String search,
            @RequestParam MultiValueMap<String, String> query, Authentication user, HttpServletResponse response) throws IOException {
        RunSummary run = runs.visible(id, user);
        List<Filter> filters = filters(query);
        Map<String, String> about = new LinkedHashMap<>();
        about.put("Tool", run.toolName());
        about.put("Version", run.version() + " (" + run.environment() + " data)");
        about.put("Step", stepId);
        about.put("Requested by", run.requestedBy());
        about.put("Finished (UTC)", String.valueOf(run.finishedAt()));
        about.put("Run", id.toString());
        about.put("Choices", run.inputs());
        about.put("Filters", filters.isEmpty() ? "" : json.writeValueAsString(filters));
        about.put("Search", search);
        about.values().removeIf(v -> v == null || v.isEmpty());
        results.export(runs.resultPath(id, stepId), new DatasetReader.Query(0, 1, sort, descending, search, filters), format, about, response,
                () -> runs.recordExport(id, stepId, format.name(), Users.person(user)));
    }

    /** The document that a step made. */
    @GetMapping("/{id}/steps/{stepId}/document")
    public void document(@PathVariable UUID id, @PathVariable String stepId, Authentication user, HttpServletResponse response) throws IOException {
        runs.visible(id, user);
        results.sendDocument(runs.resultPath(id, stepId), response, format -> runs.recordExport(id, stepId, format.name(), Users.person(user)));
    }

    /** How a step's result differs from the same step in an earlier run of the tool. */
    @GetMapping("/{id}/steps/{stepId}/changes")
    public ResultPage changes(@PathVariable UUID id, @PathVariable String stepId, @RequestParam UUID since, @RequestParam(defaultValue = "false") boolean unchanged,
            @RequestParam MultiValueMap<String, String> query, Authentication user) {
        if (!runs.visible(id, user).toolId().equals(runs.visible(since, user).toolId())) {
            throw new IllegalArgumentException("Only runs of the same tool can be compared");
        }
        List<String> keys = query.getOrDefault("by", List.of());
        List<String> measures = query.getOrDefault("measure", List.of());
        if (keys.size() > MAX_KEYS || measures.size() > MAX_MEASURES) {
            throw new IllegalArgumentException("Too many columns");
        }
        return results.compare(runs.resultPath(since, stepId), runs.resultPath(id, stepId), new Comparison(keys, measures, unchanged, MAX_PAGE));
    }

    /** Each filter is JSON, such as {"column":"country","values":["IT",null]}, because a column can have any name. */
    private List<Filter> filters(MultiValueMap<String, String> query) {
        List<String> texts = query.getOrDefault("filter", List.of());
        if (texts.size() > MAX_FILTERS) {
            throw new IllegalArgumentException("Too many filters");
        }
        try {
            return texts.stream().map(text -> json.readValue(text, Filter.class)).toList();
        } catch (JacksonException e) {
            throw new IllegalArgumentException("A filter could not be read", e);
        }
    }

    /** What a step sent to its data source, with the values written in. */
    @ToolEditorOnly
    @GetMapping("/{id}/steps/{stepId}/query")
    public QueryText query(@PathVariable UUID id, @PathVariable String stepId, Authentication user) {
        runs.visible(id, user);
        return new QueryText(runs.query(id, stepId), null);
    }

    /** Shows the query that a step would run with these inputs, without running it. The definition need not be saved. */
    @ToolEditorOnly
    @PostMapping("/query-preview")
    public QueryText preview(@Valid @RequestBody PreviewRequest request, Authentication user) {
        if (request.runId() != null) {
            runs.visible(request.runId(), user);
        }
        try {
            StepSpec step = request.definition().step(request.stepId());
            Map<String, Object> inputs = InputValues.parse(request.definition().inputs(), request.inputs());
            Map<String, Object> values = StepQuery.values(step, inputs, id -> review.earlier(request.runId(), id));
            return new QueryText(StepQuery.readable(step, values), null);
        } catch (IllegalArgumentException | StepException e) {
            return new QueryText(null, e.getMessage());
        }
    }

    /** Checks a tool while it is being built: what is wrong, where each choice is used, and the queries that different choices make. */
    @ToolEditorOnly
    @PostMapping("/review")
    public Review review(@Valid @RequestBody ReviewRequest request, Authentication user) {
        if (request.runId() != null) {
            runs.visible(request.runId(), user);
        }
        return review.review(request.definition(), request.cases(), request.runId());
    }
}
