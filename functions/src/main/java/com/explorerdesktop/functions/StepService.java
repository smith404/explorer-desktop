// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import com.azure.storage.blob.models.BlobImmutabilityPolicyMode;
import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.DatasetException;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.dataset.PartWriter;
import com.explorerdesktop.dataset.UnstorableValueException;
import com.explorerdesktop.dataset.Summary;
import com.explorerdesktop.dataset.WorkDirectories;
import com.explorerdesktop.engine.model.InputType;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.LimitResult;
import com.explorerdesktop.engine.model.LimitSpec;
import com.explorerdesktop.engine.model.ListSpec.Item;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.query.QueryParameters;
import com.explorerdesktop.engine.query.StepQuery;
import com.explorerdesktop.engine.step.DataSources;
import com.explorerdesktop.engine.step.SourceConnection;
import com.explorerdesktop.engine.step.StepContext;
import com.explorerdesktop.engine.step.StepException;
import com.explorerdesktop.engine.step.StepExecutor;
import com.explorerdesktop.engine.store.ListStore;
import com.explorerdesktop.engine.store.ResultStore;
import com.explorerdesktop.engine.store.RunStore;
import com.explorerdesktop.functions.Messages.DaxMessage;
import com.explorerdesktop.functions.Messages.DaxParameter;
import com.explorerdesktop.functions.Messages.DaxReply;
import com.explorerdesktop.functions.Messages.DaxRequest;
import com.explorerdesktop.functions.Messages.Plan;
import com.explorerdesktop.functions.Messages.PlannedStep;
import com.explorerdesktop.functions.Messages.StepFailure;
import com.explorerdesktop.functions.Messages.StepOutcome;
import com.explorerdesktop.functions.Messages.StepRef;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** The work behind each function, kept free of Azure Functions types so it can be tested. */
public final class StepService {

    private static final Logger LOG = LoggerFactory.getLogger(StepService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long MAX_CHECKED_BYTES = 1L << 30;
    private static final int MAX_CHECKED_GROUPS = 100_000;
    private static final int MAX_DELETED_RUNS = 1_000;
    private static final DateTimeFormatter DATE_AND_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private final RunStore runs;
    private final ResultStore results;
    private final Map<StepType, StepExecutor> executors;
    private final DataSources sources;
    private final ListStore lists;
    private final Consumer<DaxMessage> daxQueue;
    private final Rules rules;

    /**
     * What an installation decides.
     *
     * @param lock how files are locked, or null where the storage account cannot do that, as on a developer's computer
     * @param queriesPerPerson how many steps of one person may read data sources at the same time
     */
    public record Rules(BlobImmutabilityPolicyMode lock, int queriesPerPerson) {
    }

    public StepService(RunStore runs, ResultStore results, Map<StepType, StepExecutor> executors,
            DataSources sources, ListStore lists, Consumer<DaxMessage> daxQueue, Rules rules) {
        this.runs = runs;
        this.results = results;
        this.executors = Map.copyOf(executors);
        this.sources = sources;
        this.lists = lists;
        this.daxQueue = daxQueue;
        this.rules = rules;
    }

    public Plan begin(String runId) {
        RunStore.Run run = runs.load(runId);
        runs.begin(runId);
        return new Plan(run.definition().waves().stream().map(wave -> wave.stream()
                .map(id -> new PlannedStep(id, run.definition().step(id).type() == StepType.DAX)).toList()).toList());
    }

    /**
     * Runs a step and stores its result. Each attempt writes to its own folder, so a retry never mixes files.
     *
     * @return FAILED if the step failed in a way that a retry will not fix
     */
    public StepOutcome execute(StepRef ref) {
        Path work = WorkDirectories.create("step");
        try {
            requireWanted(ref.runId());
            RunStore.Run run = runs.load(ref.runId());
            StepSpec step = run.definition().step(ref.stepId());
            String target = newResultPath(ref);
            SourceConnection connection = step.type().needsConnection()
                    ? sources.find(step.connection(), run.environment()) : null;
            StepOutcome early = begin(ref, connection);
            if (early != null) {
                return early;
            }
            Map<String, Object> values = query(run, step, work);
            if (reuse(run, step, connection, values)) {
                return StepOutcome.SUCCEEDED;
            }
            Map<String, List<Path>> datasets = step.type() == StepType.SCRIPT ? download(ref.runId(), step, work) : Map.of();
            PartWriter.Sink sink = (name, file) -> {
                requireWanted(ref.runId());
                results.upload(target, name, file);
            };
            Manifest manifest = step.type() == StepType.LIST ? copyList(step.code(), run.environment(), work, sink)
                    : executors.get(step.type()).execute(new StepContext(step, connection, values, datasets, work, sink,
                            () -> runs.hasStopped(ref.runId())));
            results.complete(target, manifest);
            runs.completeStep(ref.runId(), ref.stepId(), target, manifest);
            return StepOutcome.SUCCEEDED;
        } catch (StepException e) {
            runs.failStep(ref.runId(), ref.stepId(), e.getMessage(), e.detail());
            return StepOutcome.FAILED;
        } catch (UnstorableValueException e) {
            runs.failStep(ref.runId(), ref.stepId(), "The step gave a value that cannot be stored", e.getMessage());
            return StepOutcome.FAILED;
        } finally {
            WorkDirectories.delete(work);
        }
    }

    /** Takes a place at the data source. Returns an outcome if there is nothing to do now: no place is free, or the step has already ended. */
    private StepOutcome begin(StepRef ref, SourceConnection source) {
        String status = source == null ? runs.beginStep(ref.runId(), ref.stepId())
                : runs.beginStep(ref.runId(), ref.stepId(), source, rules.queriesPerPerson());
        return switch (status) {
            case "RUNNING" -> null;
            case "PENDING" -> StepOutcome.WAITING;
            case "SUCCEEDED" -> StepOutcome.SUCCEEDED;
            default -> StepOutcome.FAILED;
        };
    }

    /** Finds what a step's query needs, and records the query before it runs. */
    private Map<String, Object> query(RunStore.Run run, StepSpec step, Path work) {
        try {
            Map<String, Object> values = StepQuery.values(step, run.inputs(),
                    id -> results.table(runs.resultPath(run.id(), id), id, work.resolve("read").resolve(id)));
            String query = StepQuery.readable(step, values);
            if (query != null) {
                runs.recordQuery(run.id(), step.id(), query);
            }
            return values;
        } catch (IllegalArgumentException e) {
            throw new StepException(e.getMessage(), e);
        }
    }

    /** Uses a stored result if the run allows it and an earlier step with the same key has one. */
    private boolean reuse(RunStore.Run run, StepSpec step, SourceConnection source, Map<String, Object> values) {
        if (step.type() == StepType.LIST) {
            return false;
        }
        String key = key(run, step, source, values);
        runs.recordKey(run.id(), step.id(), key);
        String path = runs.reusable(run.id(), key);
        return path != null && results.exists(path) && runs.reuse(run.id(), step.id(), key, path);
    }

    /** Stands for everything that a step's result depends on, except the data in its source. */
    private String key(RunStore.Run run, StepSpec step, SourceConnection source, Map<String, Object> values) {
        List<Object> parts = new ArrayList<>(List.of(step.type(), run.environment()));
        if (source != null) {
            parts.addAll(List.of(source.server(), source.database(), String.valueOf(source.username())));
        }
        if (step.type() == StepType.SCRIPT) {
            parts.addAll(List.of(step.code(), new TreeMap<>(values)));
            addResults(run, step, parts);
        } else if (step.type() == StepType.DOCUMENT) {
            parts.addAll(List.of(step.code(), step.layout() == null ? step.template().id() : step.layout(), new TreeMap<>(run.inputs())));
            addResults(run, step, parts);
        } else {
            parts.addAll(StepQuery.sent(step, values));
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(parts)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void addResults(RunStore.Run run, StepSpec step, List<Object> parts) {
        step.dependsOn().forEach(id -> parts.add(List.of(id, runs.resultPath(run.id(), id))));
    }

    /** Queues a DAX step for the .NET function, unless a stored result can be used. */
    public StepOutcome submitDax(StepRef ref) {
        Path work = WorkDirectories.create("dax");
        try {
            requireWanted(ref.runId());
            RunStore.Run run = runs.load(ref.runId());
            StepSpec step = run.definition().step(ref.stepId());
            SourceConnection source = sources.find(step.connection(), run.environment());
            StepOutcome early = begin(ref, source);
            if (early != null) {
                return early;
            }
            Map<String, Object> values = query(run, step, work);
            if (reuse(run, step, source, values)) {
                return StepOutcome.SUCCEEDED;
            }
            QueryParameters.NamedDax query = QueryParameters.dax(step.code(), values);
            List<DaxParameter> parameters = query.values().entrySet().stream().map(p -> new DaxParameter(p.getKey(),
                    typeName(p.getValue()), text(p.getValue()))).toList();
            String path = newResultPath(ref);
            results.write(path + "/request.json", JSON.writeValueAsString(new DaxRequest(source.server(), source.database(), query.dax(), parameters)));
            daxQueue.accept(new DaxMessage(ref.runId(), ref.stepId(), path));
            return StepOutcome.SENT;
        } catch (StepException e) {
            runs.failStep(ref.runId(), ref.stepId(), e.getMessage(), e.detail());
            return StepOutcome.FAILED;
        } catch (IllegalArgumentException e) {
            runs.failStep(ref.runId(), ref.stepId(), e.getMessage(), null);
            return StepOutcome.FAILED;
        } finally {
            WorkDirectories.delete(work);
        }
    }

    private static String text(Object value) {
        return value instanceof LocalDateTime time ? DATE_AND_TIME.format(time) : InputValues.text(value);
    }

    private static String typeName(Object value) {
        return switch (value) {
            case Long ignored -> InputType.INTEGER.name();
            case BigDecimal ignored -> InputType.DECIMAL.name();
            case LocalDate ignored -> InputType.DATE.name();
            case LocalDateTime ignored -> InputType.DATE.name();
            case Boolean ignored -> InputType.BOOLEAN.name();
            case null, default -> InputType.TEXT.name();
        };
    }

    /** Makes a shared list available to later steps. {@code position} keeps its order, such as the order of a rating scale. */
    private Manifest copyList(String name, String environment, Path work, PartWriter.Sink sink) {
        List<Item> items = lists.current(name, environment)
                .orElseThrow(() -> new StepException("List '" + name + "' has no values yet"));
        List<Column> columns = List.of(Column.of("position", ColumnType.LONG), Column.of("value", ColumnType.STRING),
                Column.of("label", ColumnType.STRING), Column.of("group", ColumnType.STRING));
        try (PartWriter writer = new PartWriter(work, columns, PartWriter.DEFAULT_ROWS_PER_PART, sink)) {
            long position = 0;
            for (Item item : items) {
                writer.write(new Object[] {++position, item.value(), item.label(), item.group()});
            }
            return writer.finish();
        }
    }

    public void daxFinished(DaxReply reply) {
        if (reply.succeeded()) {
            runs.completeStep(reply.runId(), reply.stepId(), reply.resultPath(), results.manifest(reply.resultPath()));
        } else {
            runs.failStep(reply.runId(), reply.stepId(), reply.error(), reply.detail());
        }
    }

    public void fail(StepFailure failure) {
        runs.failStep(failure.runId(), failure.stepId(), failure.error(), failure.detail());
    }

    /**
     * Passes on that a run was cancelled to the DAX function, which cannot read the database and looks for this file instead.
     *
     * @return the steps that may still be waiting for something
     */
    public List<String> stop(String runId) {
        results.write(folder(runId) + "cancelled", "");
        return runs.openSteps(runId);
    }

    public Map<String, String> unfinished(int minutes) {
        return runs.unfinished(minutes);
    }

    /** Ends a run that nobody is working on any more. */
    public void interrupted(String runId) {
        if (!runs.openSteps(runId).isEmpty()) {
            runs.failRunning(runId, "The run was interrupted. Please start it again");
        }
        finish(runId);
    }

    /** Checks the run against the limits of its tool, and then ends it, so that nobody sees a finished run that is not yet checked. */
    public void finish(String runId) {
        RunStore.Run run = runs.load(runId);
        if (!runs.hasStopped(runId) && !run.definition().limits().isEmpty()) {
            runs.recordLimits(runId, run.definition().limits().stream().map(limit -> check(run, limit)).toList());
        }
        Instant until = runs.keepFor(runId, run.definition().daysKept(run.environment()));
        if (run.definition().locksResults(run.environment())) {
            protect(runId, until);
        }
        runs.finish(runId);
    }

    /** Protected runs never use the files of other runs, so everything that belongs to one is in its own folder. */
    private void protect(String runId, Instant until) {
        if (rules.lock() == null) {
            LOG.warn("The results of run {} should be locked, but this storage account is not set up for it", runId);
            return;
        }
        results.lock(folder(runId), until, rules.lock());
        if (BlobImmutabilityPolicyMode.LOCKED.equals(rules.lock())) {
            runs.recordLock(runId);
        }
    }

    /** Deletes results that have been kept for long enough. One that cannot be deleted is tried again the next time. */
    public void deleteExpired() {
        for (String runId : runs.expired(MAX_DELETED_RUNS)) {
            try {
                results.delete(folder(runId), runs.sharedResults(runId));
                runs.ownResults(runId).forEach(path -> results.delete(path + "/", List.of()));
                runs.recordDeleted(runId);
            } catch (RuntimeException e) {
                LOG.warn("The results of run {} could not be deleted", runId, e);
            }
        }
    }

    private static String folder(String runId) {
        return "runs/" + runId + "/";
    }

    /** A limit that cannot be checked says why. It never makes the run fail. */
    private LimitResult check(RunStore.Run run, LimitSpec limit) {
        Path work = WorkDirectories.create("limit");
        try {
            String path = runs.resultPath(run.id(), limit.step());
            Manifest manifest = results.manifest(path);
            if (manifest.bytes() > MAX_CHECKED_BYTES) {
                return LimitResult.unknown(limit, "The result is too large to check. Reduce it in a step first");
            }
            if (manifest.parts().isEmpty()) {
                boolean counts = limit.calculation() == Summary.Function.COUNT || limit.calculation() == Summary.Function.DISTINCT;
                return LimitResult.of(limit, counts && !limit.hasGroups() ? List.of(List.of(0L)) : List.of());
            }
            List<Path> files = results.download(path, manifest.parts().stream().map(Part::name).toList(), work.resolve("in"));
            DatasetReader.Page page = new DatasetReader(work).summarise(files, manifest.columns(), new Summary(limit.hasGroups() ? List.of(limit.by()) : List.of(),
                    List.of(new Summary.Measure(limit.calculation(), limit.column())), MAX_CHECKED_GROUPS, List.of()));
            return page.total() > MAX_CHECKED_GROUPS ? LimitResult.unknown(limit, "There are too many groups to check") : LimitResult.of(limit, page.rows());
        } catch (StepException | IllegalArgumentException e) {
            return LimitResult.unknown(limit, e.getMessage());
        } catch (DatasetException e) {
            LOG.warn("Limit {} of run {} could not be calculated", limit.name(), run.id(), e);
            return LimitResult.unknown(limit, "It could not be calculated. Check that step '%s' gives a column '%s'".formatted(limit.step(), limit.column()));
        } catch (RuntimeException e) {
            LOG.warn("Limit {} of run {} could not be checked", limit.name(), run.id(), e);
            return LimitResult.unknown(limit, "The result could not be read");
        } finally {
            WorkDirectories.delete(work);
        }
    }

    private void requireWanted(String runId) {
        if (runs.hasStopped(runId)) {
            throw new StepException(StepException.CANCELLED);
        }
    }

    private static String newResultPath(StepRef ref) {
        return folder(ref.runId()) + ref.stepId() + "/" + UUID.randomUUID();
    }

    private Map<String, List<Path>> download(String runId, StepSpec step, Path work) {
        Map<String, List<Path>> datasets = new HashMap<>();
        for (String source : step.dependsOn()) {
            String path = runs.resultPath(runId, source);
            List<String> names = results.manifest(path).parts().stream().map(Part::name).toList();
            datasets.put(source, results.download(path, names, work.resolve("in").resolve(source)));
        }
        return datasets;
    }
}
