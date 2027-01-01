// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.store;

import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.LimitResult;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.step.SourceConnection;
import com.explorerdesktop.engine.step.StepException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads runs and records their progress, for the background workers. */
public final class RunStore {

    private static final int MAX_ERROR = 4_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Database db;

    /** A run with its definition and typed inputs. */
    public record Run(String id, ToolDefinition definition, Map<String, Object> inputs, String environment,
            String status) {
    }

    public RunStore(DataSource dataSource) {
        this.db = new Database(dataSource);
    }

    public Run load(String runId) {
        return db.query("SELECT definition, inputs, environment, status FROM run WHERE id = ?", rows -> {
            if (!rows.next()) {
                throw new StepException("Run not found");
            }
            ToolDefinition definition = ToolDefinition.fromJson(rows.getString(1));
            Map<String, Object> submitted = JSON.readValue(rows.getString(2), new TypeReference<Map<String, Object>>() { });
            return new Run(runId, definition, InputValues.parse(definition.inputs(), submitted), rows.getString(3),
                    rows.getString(4));
        }, runId);
    }

    /** Marks a queued run as running. */
    public void begin(String runId) {
        db.update("UPDATE run SET status = 'RUNNING', started_at = SYSUTCDATETIME() WHERE id = ? AND status = 'QUEUED'", runId);
    }

    /** True once nobody wants the results any more: the run was cancelled, or it has ended. */
    public boolean hasStopped(String runId) {
        return db.query("SELECT status FROM run WHERE id = ?",
                rows -> !rows.next() || !List.of("QUEUED", "RUNNING").contains(rows.getString(1)), runId);
    }

    /** Marks a step as running that does not read a data source. Returns its status. */
    public String beginStep(String runId, String stepId) {
        db.update("""
                UPDATE run_step SET status = 'RUNNING', started_at = COALESCE(started_at, SYSUTCDATETIME())
                WHERE run_id = ? AND step_id = ? AND status IN ('PENDING', 'RUNNING')""", runId, stepId);
        return texts("SELECT status FROM run_step WHERE run_id = ? AND step_id = ?", runId, stepId).getFirst();
    }

    /**
     * Marks a step as running if its data source and the person who asked for it have a place free. A step gives its place back by
     * ending. Returns its status, which stays PENDING while there is no place.
     */
    public String beginStep(String runId, String stepId, SourceConnection source, int perPerson) {
        // One at a time, so that two steps cannot both take the last place.
        return db.query("""
                SET NOCOUNT ON;
                SET XACT_ABORT ON;
                DECLARE @run UNIQUEIDENTIFIER = ?, @step VARCHAR(40) = ?, @source VARCHAR(60) = ?, @places INT = ?, @own INT = ?, @turn INT;
                BEGIN TRANSACTION;
                EXEC @turn = sp_getapplock @Resource = 'run-step-places', @LockMode = 'Exclusive', @LockTimeout = 30000;
                IF @turn < 0 THROW 50000, 'Could not count the running queries', 1;
                UPDATE run_step SET source = @source WHERE run_id = @run AND step_id = @step AND status = 'PENDING';
                UPDATE t SET status = 'RUNNING', started_at = SYSUTCDATETIME() FROM run_step t JOIN run r ON r.id = t.run_id
                WHERE t.run_id = @run AND t.step_id = @step AND t.status = 'PENDING'
                  AND (SELECT COUNT(*) FROM run_step s WHERE s.source = @source AND s.status = 'RUNNING') < @places
                  AND (SELECT COUNT(*) FROM run_step s JOIN run o ON o.id = s.run_id
                       WHERE s.source IS NOT NULL AND s.status = 'RUNNING' AND o.owner_id = r.owner_id) < @own;
                COMMIT;
                SELECT status FROM run_step WHERE run_id = @run AND step_id = @step;""", rows -> {
            rows.next();
            return rows.getString(1);
        }, runId, stepId, source.place(), source.maxQueries(), perPerson);
    }

    /** Runs that should have ended or moved on by now, oldest first, with their status. */
    public Map<String, String> unfinished(int minutes) {
        return db.query("""
                SELECT LOWER(CONVERT(CHAR(36), id)), status FROM run
                WHERE status IN ('QUEUED', 'RUNNING', 'CANCELLING') AND requested_at < DATEADD(MINUTE, ?, SYSUTCDATETIME())
                ORDER BY requested_at""", rows -> {
            Map<String, String> found = new LinkedHashMap<>();
            while (rows.next()) {
                found.put(rows.getString(1), rows.getString(2));
            }
            return found;
        }, -minutes);
    }

    /** The steps of a run that have not ended. */
    public List<String> openSteps(String runId) {
        return texts("SELECT step_id FROM run_step WHERE run_id = ? AND status IN ('PENDING', 'RUNNING') ORDER BY position", runId);
    }

    /** Fails the steps that were running. If there were none, the next step says why the run ended. */
    public void failRunning(String runId, String error) {
        String sql = "UPDATE run_step SET status = 'FAILED', error = ?, finished_at = SYSUTCDATETIME() WHERE run_id = ? AND ";
        if (db.update(sql + "status = 'RUNNING'", error, runId) == 0) {
            db.update(sql + "position = (SELECT MIN(n.position) FROM run_step n WHERE n.run_id = ? AND n.status = 'PENDING')", error, runId, runId);
        }
    }

    /** Keeps the query or path that a step used, as a record of what was read. */
    public void recordQuery(String runId, String stepId, String query) {
        db.update("UPDATE run_step SET query = ? WHERE run_id = ? AND step_id = ?", query, runId, stepId);
    }

    /** Keeps what the step's result depends on, so that a later run can use it again. */
    public void recordKey(String runId, String stepId, String key) {
        db.update("UPDATE run_step SET reuse_key = ? WHERE run_id = ? AND step_id = ?", key, runId, stepId);
    }

    /**
     * The newest result with this key whose data is recent enough for the run, or null. Runs that did not ask for this find nothing.
     * Other people's private runs are left out, because their times would show on the page.
     */
    public String reusable(String runId, String key) {
        return db.query("""
                SELECT TOP (1) s.result_path FROM run_step s JOIN run r ON r.id = ? JOIN run o ON o.id = s.run_id AND (o.private_run = 0 OR o.owner_id = r.owner_id)
                WHERE s.reuse_key = ? AND s.status = 'SUCCEEDED' AND s.data_at >= r.reuse_since
                ORDER BY s.data_at DESC""", rows -> rows.next() ? rows.getString(1) : null, runId, key);
    }

    /** Completes a step with the result of an earlier one, which keeps the time that its data was read. */
    public boolean reuse(String runId, String stepId, String key, String resultPath) {
        return db.update("""
                UPDATE t SET status = 'SUCCEEDED', result_path = f.result_path, row_count = f.row_count, byte_count = f.byte_count,
                    data_at = f.data_at, finished_at = SYSUTCDATETIME()
                FROM run_step t CROSS APPLY (
                    SELECT TOP (1) * FROM run_step s WHERE s.reuse_key = ? AND s.result_path = ? AND s.status = 'SUCCEEDED' ORDER BY s.data_at) f
                WHERE t.run_id = ? AND t.step_id = ? AND t.status = 'RUNNING'""", key, resultPath, runId, stepId) > 0;
    }

    public void completeStep(String runId, String stepId, String resultPath, Manifest manifest) {
        db.update("""
                UPDATE run_step SET status = 'SUCCEEDED', result_path = ?, row_count = ?, byte_count = ?,
                    data_at = started_at, finished_at = SYSUTCDATETIME()
                WHERE run_id = ? AND step_id = ? AND status = 'RUNNING'""",
                resultPath, manifest.rows(), manifest.bytes(), runId, stepId);
    }

    /** @param detail the technical reason, which only Tool Admins see, or null */
    public void failStep(String runId, String stepId, String error, String detail) {
        db.update("""
                UPDATE run_step SET status = 'FAILED', error = ?, error_detail = ?, finished_at = SYSUTCDATETIME()
                WHERE run_id = ? AND step_id = ? AND status IN ('PENDING', 'RUNNING')""",
                shortened(String.valueOf(error)), shortened(detail), runId, stepId);
    }

    private static String shortened(String text) {
        return text == null ? null : text.substring(0, Math.min(text.length(), MAX_ERROR));
    }

    public String resultPath(String runId, String stepId) {
        return db.query("SELECT result_path FROM run_step WHERE run_id = ? AND step_id = ? AND status = 'SUCCEEDED'", rows -> {
            if (!rows.next()) {
                throw new StepException("Step '" + stepId + "' has no result");
            }
            return rows.getString(1);
        }, runId, stepId);
    }

    /** Keeps how the run did against the limits of its tool. */
    public void recordLimits(String runId, List<LimitResult> results) {
        LimitResult.Outcome worst = results.stream().map(LimitResult::outcome).max(Comparator.naturalOrder()).orElseThrow();
        db.update("UPDATE run SET outcome = ?, limit_results = ? WHERE id = ?", worst.name(), JSON.writeValueAsString(results), runId);
    }

    /** Decides until when the results are kept. Asking again gives the same time. */
    public Instant keepFor(String runId, int days) {
        db.update("UPDATE run SET keep_until = DATEADD(DAY, ?, SYSUTCDATETIME()) WHERE id = ? AND keep_until IS NULL", days, runId);
        return db.query("SELECT keep_until FROM run WHERE id = ?", rows -> {
            rows.next();
            return rows.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC);
        }, runId);
    }

    /** Notes that the files of a run can no longer be changed by anyone. */
    public void recordLock(String runId) {
        db.update("UPDATE run SET results_locked = 1 WHERE id = ?", runId);
    }

    /** Runs whose results have been kept for long enough, oldest first. A shared list keeps its newest values, because tools use them. */
    public List<String> expired(int limit) {
        return texts("""
                SELECT TOP (?) LOWER(CONVERT(CHAR(36), r.id)) FROM run r JOIN item i ON i.id = r.item_id
                WHERE r.keep_until < SYSUTCDATETIME() AND r.results_deleted_at IS NULL
                  AND NOT (i.kind = 'LIST' AND r.status = 'SUCCEEDED' AND NOT EXISTS (
                      SELECT 1 FROM run n WHERE n.item_id = r.item_id AND n.version = r.version AND n.environment = r.environment
                        AND n.status = 'SUCCEEDED' AND n.requested_at > r.requested_at))
                ORDER BY r.keep_until""", limit);
    }

    /** Results that only this run uses, which can be those of an earlier run that is gone. */
    public List<String> ownResults(String runId) {
        return texts("""
                SELECT DISTINCT s.result_path FROM run_step s WHERE s.run_id = ? AND s.result_path IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM run_step o WHERE o.result_path = s.result_path AND o.run_id <> s.run_id)""", runId);
    }

    /** Results of this run that later runs used again, and still need. */
    public List<String> sharedResults(String runId) {
        return texts("""
                SELECT DISTINCT s.result_path FROM run_step s WHERE s.run_id = ?
                  AND EXISTS (SELECT 1 FROM run_step o WHERE o.result_path = s.result_path AND o.run_id <> s.run_id)""", runId);
    }

    private List<String> texts(String sql, Object... values) {
        return db.query(sql, rows -> {
            List<String> texts = new ArrayList<>();
            while (rows.next()) {
                texts.add(rows.getString(1));
            }
            return texts;
        }, values);
    }

    /** The run itself stays, with who asked for it, its choices and its queries. */
    public void recordDeleted(String runId) {
        db.update("UPDATE run_step SET result_path = NULL WHERE run_id = ?", runId);
        db.update("UPDATE run SET results_deleted_at = SYSUTCDATETIME() WHERE id = ?", runId);
    }

    /** Sets the final status from the steps, and marks steps that never started as skipped. */
    public void finish(String runId) {
        db.update("UPDATE run_step SET status = 'SKIPPED' WHERE run_id = ? AND status = 'PENDING'", runId);
        db.update("""
                UPDATE run SET finished_at = SYSUTCDATETIME(), status = CASE
                    WHEN status = 'CANCELLING' THEN 'CANCELLED'
                    WHEN EXISTS (SELECT 1 FROM run_step s WHERE s.run_id = run.id AND s.status <> 'SUCCEEDED') THEN 'FAILED'
                    ELSE 'SUCCEEDED' END
                WHERE id = ? AND status IN ('QUEUED', 'RUNNING', 'CANCELLING')""", runId);
    }
}
