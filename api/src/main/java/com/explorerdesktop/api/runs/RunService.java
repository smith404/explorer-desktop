// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.security.Users;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.LimitResult;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Starts, lists and cancels runs. */
@Service
public class RunService {

    private static final Logger LOG = LoggerFactory.getLogger(RunService.class);
    private static final int REUSE_HOURS = 24;
    private static final String RUN_COLUMNS = """
            SELECT r.id, r.item_id AS tool_id, i.name AS tool_name, r.version, r.environment, r.status, r.inputs,
                r.requested_by, r.requested_at, r.started_at, r.finished_at, r.seen_at, r.outcome, r.scenario, r.owner_id, r.private_run,
                r.keep_until, r.results_locked, r.results_deleted_at,
                (SELECT TOP (1) n.kind FROM run_note n WHERE n.run_id = r.id AND n.kind <> 'NOTE' ORDER BY n.id DESC) AS decision
            FROM run r JOIN item i ON i.id = r.item_id
            """;
    private final JdbcClient db;
    private final ToolService tools;
    private final RunQueue queue;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    /**
     * A run in a list.
     *
     * @param outcome how it did against the limits of the tool, or null if there are none
     * @param scenario name of the scenario it was started with, or null
     * @param ownerId fixed identifier of the person who asked for it, which stays on the server
     * @param privateRun true if only its owner sees it
     * @param keepUntil when its results are deleted, or null while it has not ended
     * @param resultsLocked true if nobody can change or delete them before then
     * @param decision whether someone signed it off or sent it back, or null
     */
    public record RunSummary(UUID id, UUID toolId, String toolName, int version, String environment, String status,
            String inputs, String requestedBy, LocalDateTime requestedAt, LocalDateTime startedAt, LocalDateTime finishedAt,
            LocalDateTime seenAt, String outcome, String scenario, @JsonIgnore String ownerId, boolean privateRun,
            LocalDateTime keepUntil, boolean resultsLocked, LocalDateTime resultsDeletedAt, String decision) {
    }

    /**
     * How to run a tool.
     *
     * @param reuse true to use recent stored results for steps that have not changed
     * @param scenario name of the scenario that the choices come from, or null
     * @param privateRun true if nobody else may see it
     */
    public record Options(boolean reuse, String scenario, boolean privateRun) {
    }

    /**
     * Progress of one step.
     *
     * @param errorDetail the technical reason of a failure, which can name servers and tables, so only Tool Admins may see it
     * @param reusedFrom when the data was read, if an earlier result was used again
     * @param waiting true while its data source is busy with other queries
     */
    public record StepStatus(String stepId, String status, Long rowCount, Long byteCount, String error, String errorDetail,
            LocalDateTime startedAt, LocalDateTime finishedAt, LocalDateTime reusedFrom, boolean waiting) {

        /** What people see who do not build tools. */
        StepStatus withoutDetail() {
            return new StepStatus(stepId, status, rowCount, byteCount, error, null, startedAt, finishedAt, reusedFrom, waiting);
        }
    }

    public RunService(JdbcClient db, ToolService tools, RunQueue queue, Audit audit, TransactionTemplate transaction,
            JsonMapper json) {
        this.db = db;
        this.tools = tools;
        this.queue = queue;
        this.audit = audit;
        this.transaction = transaction;
        this.json = json;
    }

    /** Stores the run with a copy of its definition, and queues it. */
    public UUID start(UUID toolId, ToolService.Version version, String environment, Map<String, Object> inputs, Options options, Person owner) {
        if (options.privateRun()) {
            requirePrivateAllowed(version.definition());
        }
        InputValues.parse(version.definition().inputs(), inputs);
        requireReady(version, environment);
        UUID id = UUID.randomUUID();
        transaction.executeWithoutResult(status -> insert(new NewRun(id, toolId, version, environment, inputs, options, owner)));
        send(id);
        return id;
    }

    /**
     * Loads the values of a shared list, unless someone else has done so in the meantime. Many people can open a tool at once.
     *
     * @param newest the newest run that the caller knows of, or null if there was none
     */
    public void load(UUID listId, ToolService.Version version, String environment, String newest, Person actor) {
        requireReady(version, environment);
        UUID id = UUID.randomUUID();
        boolean first = Boolean.TRUE.equals(transaction.execute(status -> {
            db.sql("SELECT name FROM item WITH (UPDLOCK, HOLDLOCK) WHERE id = ?").param(listId).query(String.class).single();
            String now = db.sql("SELECT TOP (1) id FROM run WHERE item_id = ? AND version = ? AND environment = ? ORDER BY requested_at DESC")
                    .params(listId, version.version(), environment).query(String.class).optional().orElse(null);
            if (!Objects.equals(now, newest)) {
                return false;
            }
            insert(new NewRun(id, listId, version, environment, Map.of(), new Options(false, null, false), actor));
            return true;
        }));
        if (first) {
            send(id);
        }
    }

    private void requireReady(ToolService.Version version, String environment) {
        List<String> problems = tools.problems(version.definition(), environment);
        if (!problems.isEmpty()) {
            throw new ConflictException(String.join(". ", problems));
        }
    }

    private void send(UUID id) {
        try {
            queue.send(id);
        } catch (RuntimeException e) {
            LOG.error("Could not queue run {}", id, e);
            db.sql("UPDATE run SET status = 'FAILED', finished_at = SYSUTCDATETIME() WHERE id = ?").param(id).update();
            throw new IllegalStateException("The run could not be queued", e);
        }
    }

    private record NewRun(UUID id, UUID toolId, ToolService.Version version, String environment, Map<String, Object> inputs, Options options, Person owner) {
    }

    private void insert(NewRun run) {
        ToolService.Version version = run.version();
        // Copying the stored text means a successful run proves exactly this definition works.
        int stored = db.sql("""
                INSERT INTO run (id, item_id, version, environment, definition, inputs, status, requested_by, owner_id, private_run, reuse_since, scenario)
                SELECT ?, item_id, version, ?, definition, ?, 'QUEUED', ?, ?, ?, DATEADD(HOUR, CAST(? AS INT), SYSUTCDATETIME()), ? FROM item_version
                WHERE item_id = ? AND version = ? AND revision = ?""").params(run.id(), run.environment(), json.writeValueAsString(run.inputs()),
                run.owner().name(), run.owner().id(), run.options().privateRun(), run.options().reuse() && !version.definition().locksResults(run.environment()) ? -REUSE_HOURS : null, run.options().scenario(), run.toolId(), version.version(), version.revision()).update();
        if (stored == 0) {
            throw new ConflictException("This version was changed at the same time. Try again.");
        }
        int position = 0;
        for (StepSpec step : version.definition().steps()) {
            db.sql("INSERT INTO run_step (run_id, step_id, position, status) VALUES (?, ?, ?, 'PENDING')")
                    .params(run.id(), step.id(), position++).update();
        }
        audit.record(run.owner(), "RUN_STARTED", run.id().toString(), run.environment() + (run.options().privateRun() ? ", private" : ""));
    }

    /**
     * The newest runs that a person can find: their own, and those of others that are not private.
     *
     * @param mine true for only their own
     * @param toolId limits the list to one tool, unless null
     */
    public List<RunSummary> list(Person person, boolean mine, boolean includeSandbox, UUID toolId, int limit) {
        return db.sql(RUN_COLUMNS + """
                WHERE i.kind = 'TOOL' AND (r.environment = 'LIVE' OR :all = 1) AND (r.item_id = :tool OR :tool IS NULL)
                  AND (r.owner_id = :person OR (:mine = 0 AND r.private_run = 0))
                ORDER BY r.requested_at DESC OFFSET 0 ROWS FETCH NEXT :limit ROWS ONLY""")
                .param("person", person.id()).param("mine", mine ? 1 : 0).param("all", includeSandbox ? 1 : 0).param("tool", toolId, java.sql.Types.CHAR).param("limit", limit).query(RunSummary.class).list();
    }

    /** A person's runs that are still going, or that ended without them having seen it. */
    public List<RunSummary> waitingFor(Person person, boolean includeSandbox, int limit) {
        return db.sql(RUN_COLUMNS + """
                WHERE i.kind = 'TOOL' AND r.owner_id = :person AND (r.environment = 'LIVE' OR :all = 1)
                  AND r.seen_at IS NULL AND r.status <> 'CANCELLED'
                ORDER BY CASE WHEN r.finished_at IS NULL THEN 0 ELSE 1 END, COALESCE(r.finished_at, r.requested_at) DESC
                OFFSET 0 ROWS FETCH NEXT :limit ROWS ONLY""")
                .param("person", person.id()).param("all", includeSandbox ? 1 : 0).param("limit", limit).query(RunSummary.class).list();
    }

    /** A person's newest run of a tool in production that has results, or is on its way to them. */
    public Optional<RunSummary> latestOf(Person person, UUID toolId) {
        return db.sql(RUN_COLUMNS + """
                WHERE i.kind = 'TOOL' AND r.owner_id = :person AND r.item_id = :tool AND r.environment = 'LIVE'
                  AND r.status IN ('QUEUED', 'RUNNING', 'SUCCEEDED') AND r.results_deleted_at IS NULL
                ORDER BY r.requested_at DESC OFFSET 0 ROWS FETCH NEXT 1 ROWS ONLY""")
                .param("person", person.id()).param("tool", toolId).query(RunSummary.class).optional();
    }

    /** Notes that a person has seen how their run ended. Other people's runs are left alone. */
    public void markSeen(UUID id, Person person) {
        db.sql("UPDATE run SET seen_at = SYSUTCDATETIME() WHERE id = ? AND owner_id = ? AND seen_at IS NULL AND finished_at IS NOT NULL")
                .params(id, person.id()).update();
    }

    public void markAllSeen(Person person) {
        db.sql("UPDATE run SET seen_at = SYSUTCDATETIME() WHERE owner_id = ? AND seen_at IS NULL AND finished_at IS NOT NULL")
                .param(person.id()).update();
    }

    /** A run that this person may see. Every request about a run comes through here. */
    public RunSummary visible(UUID id, Authentication user) {
        RunSummary run = get(id);
        if (!Users.canSeeRun(user, run.environment(), run.ownerId(), run.privateRun())) {
            throw missing();
        }
        if (run.privateRun() && !Users.owns(user, run.ownerId())) {
            audit.recordVisit(Users.person(user), "RUN_OPENED_WHILE_PRIVATE", run.id().toString(), "Run of " + run.requestedBy());
        }
        return run;
    }

    private RunSummary get(UUID id) {
        return db.sql(RUN_COLUMNS + "WHERE r.id = ?").param(id).query(RunSummary.class).optional()
                .orElseThrow(() -> missing());
    }

    /** A run that someone may not see looks the same as one that does not exist. */
    private static NoSuchElementException missing() {
        return new NoSuchElementException("This run does not exist, or it is private");
    }

    /** Hides a run from everyone but its owner, or shows it again. Results that someone signed off or sent back stay where they can be seen. */
    public void setPrivate(RunSummary run, boolean wanted, Person owner) {
        if (wanted) {
            requirePrivateAllowed(definition(run.id()));
        }
        transaction.executeWithoutResult(status -> {
            if (wanted && lockForDecision(run.id()).decision() != null) {
                throw new ConflictException("This run has been signed off or sent back, so it cannot be private");
            }
            if (db.sql("UPDATE run SET private_run = :wanted WHERE id = :id AND private_run <> :wanted").param("wanted", wanted).param("id", run.id()).update() > 0) {
                audit.record(owner, wanted ? "RUN_MADE_PRIVATE" : "RUN_MADE_VISIBLE", run.id().toString(), run.environment());
            }
        });
    }

    /** Waits for anyone who is deciding about the run, or hiding it, and keeps others from it until the transaction ends. */
    RunSummary lockForDecision(UUID id) {
        db.sql("SELECT private_run FROM run WITH (UPDLOCK, HOLDLOCK) WHERE id = ?").param(id).query(Boolean.class).single();
        return get(id);
    }

    private static void requirePrivateAllowed(ToolDefinition tool) {
        if (!tool.allowsPrivateRuns()) {
            throw new ConflictException("Runs of this tool cannot be private");
        }
    }

    /** The definition a run used, which may differ from the tool's current one. */
    public ToolDefinition definition(UUID id) {
        return ToolDefinition.fromJson(db.sql("SELECT definition FROM run WHERE id = ?").param(id).query(String.class).single());
    }

    /** How a run did against each limit of its tool. */
    public List<LimitResult> limits(UUID id) {
        return db.sql("SELECT limit_results FROM run WHERE id = ? AND limit_results IS NOT NULL").param(id).query(String.class).optional()
                .map(text -> json.readValue(text, new TypeReference<List<LimitResult>>() { })).orElse(List.of());
    }

    public Map<String, Object> inputs(RunSummary run) {
        return json.readValue(run.inputs(), new TypeReference<Map<String, Object>>() { });
    }

    public List<StepStatus> steps(UUID id) {
        return db.sql("""
                SELECT step_id, status, row_count, byte_count, error, error_detail, started_at, finished_at,
                    CASE WHEN data_at < started_at THEN data_at END AS reused_from,
                    CAST(CASE WHEN status = 'PENDING' AND source IS NOT NULL THEN 1 ELSE 0 END AS BIT) AS waiting
                FROM run_step WHERE run_id = ? ORDER BY position""").param(id).query(StepStatus.class).list();
    }

    /** The query a step ran, or blank if it had none. */
    public String query(UUID id, String stepId) {
        return db.sql("SELECT COALESCE(query, '') FROM run_step WHERE run_id = ? AND step_id = ?").params(id, stepId).query(String.class)
                .optional().orElseThrow(() -> new NoSuchElementException("Step not found"));
    }

    public String resultPath(UUID id, String stepId) {
        return db.sql("SELECT result_path FROM run_step WHERE run_id = ? AND step_id = ? AND result_path IS NOT NULL")
                .params(id, stepId).query(String.class).optional().orElseThrow(() -> new NoSuchElementException(get(id).resultsDeletedAt() == null
                        ? "This step has no result" : "The results of this run were deleted, because its tool keeps them for a limited time"));
    }

    /** The steps whose results can be read. */
    public Set<String> stepsWithResults(UUID id) {
        return Set.copyOf(db.sql("SELECT step_id FROM run_step WHERE run_id = ? AND result_path IS NOT NULL").param(id).query(String.class).list());
    }

    /** Notes who took a copy of a result out of the application. */
    public void recordExport(UUID id, String stepId, String format, Person actor) {
        audit.record(actor, "RESULT_EXPORTED", id.toString(), stepId + " as " + format);
    }

    /** Queries that are running are stopped at their data source within a few seconds. */
    public void cancel(UUID id, Person actor) {
        int changed = db.sql("UPDATE run SET status = 'CANCELLING' WHERE id = ? AND status IN ('QUEUED', 'RUNNING')")
                .param(id).update();
        if (changed == 0) {
            throw new ConflictException("This run has already ended");
        }
        audit.record(actor, "RUN_CANCELLED", id.toString(), null);
        try {
            queue.cancel(id);
        } catch (RuntimeException e) {
            LOG.warn("Could not tell the workers that run {} was cancelled. They will notice it later", id, e);
        }
    }
}
