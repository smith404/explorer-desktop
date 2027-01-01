// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.activity;

import com.explorerdesktop.api.security.AdminOnly;
import com.explorerdesktop.api.security.ToolEditorOnly;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Who did what, and how much each tool is used. */
@RestController
@RequestMapping("/api/activity")
public class ActivityController {

    private static final int MAX_EVENTS = 1_000;
    private static final int MAX_DAYS = 3_650;
    private final JdbcClient db;

    /**
     * Something that someone did.
     *
     * @param subject what it was done to. For a run, the name of its tool
     * @param runId the run it was done to, or null
     */
    public record Event(long id, LocalDateTime occurredAt, String actorId, String actor, String action, String subject, String detail, UUID runId) {
    }

    /**
     * How a tool is used in production.
     *
     * @param minutes how long a run that succeeded takes on average
     * @param breached runs that went past a limit
     */
    public record Usage(UUID id, String name, long runs, long people, long failed, Double minutes, long breached, LocalDateTime lastRunAt) {
    }

    public ActivityController(JdbcClient db) {
        this.db = db;
    }

    /** The newest events in a period, whose texts contain some words. */
    @AdminOnly
    @GetMapping
    public List<Event> events(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "") String find) {
        return db.sql("""
                SELECT TOP (%d) e.id, e.occurred_at, e.actor_id, e.actor, e.action, COALESCE(i.name, e.subject) AS subject, e.detail, r.id AS run_id
                FROM audit_event e
                LEFT JOIN run r ON (e.action LIKE 'RUN[_]%%' OR e.action = 'RESULT_EXPORTED') AND r.id = TRY_CAST(e.subject AS UNIQUEIDENTIFIER)
                LEFT JOIN item i ON i.id = r.item_id
                WHERE e.occurred_at >= :from AND e.occurred_at < DATEADD(DAY, 1, CAST(:to AS DATETIME2))
                  AND (:find = '' OR CHARINDEX(:find, CONCAT_WS(' ', e.actor, e.actor_id, REPLACE(e.action, '_', ' '), COALESCE(i.name, e.subject), e.detail)) > 0)
                ORDER BY e.id DESC""".formatted(MAX_EVENTS))
                .param("from", from).param("to", to).param("find", find.trim()).query(Event.class).list();
    }

    @ToolEditorOnly
    @GetMapping("/tools")
    public List<Usage> usage(@RequestParam(defaultValue = "90") int days) {
        return db.sql("""
                SELECT i.id, i.name, COUNT(r.id) AS runs, COUNT(DISTINCT r.owner_id) AS people, COUNT(CASE WHEN r.status = 'FAILED' THEN 1 END) AS failed,
                    AVG(CASE WHEN r.status = 'SUCCEEDED' THEN DATEDIFF(SECOND, r.started_at, r.finished_at) / 60.0 END) AS minutes,
                    COUNT(CASE WHEN r.outcome = 'BREACHED' THEN 1 END) AS breached, MAX(r.requested_at) AS last_run_at
                FROM item i JOIN item_version v ON v.item_id = i.id AND v.stage = 'LIVE'
                LEFT JOIN run r ON r.item_id = i.id AND r.environment = 'LIVE' AND r.requested_at >= DATEADD(DAY, -CAST(:days AS INT), SYSUTCDATETIME())
                WHERE i.kind = 'TOOL' GROUP BY i.id, i.name ORDER BY runs DESC, i.name""")
                .param("days", Math.clamp(days, 1, MAX_DAYS)).query(Usage.class).list();
    }
}
