// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.scenarios;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.security.Users;
import com.explorerdesktop.api.tools.ToolService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Named choices for a tool, which people keep for themselves or share, and can have run by themselves. */
@Service
public class ScenarioService {

    private static final int MAX_INPUTS = 200_000;
    private static final int MAX_PROBLEM = 1_000;
    private static final String COLUMNS = "SELECT id, item_id, name, inputs, owner, owner_id, shared, changed_at, schedule, next_run_at, last_problem FROM scenario ";
    private final JdbcClient db;
    private final ToolService tools;
    private final Audit audit;
    private final JsonMapper json;

    /**
     * A scenario.
     *
     * @param inputs only the choices that differ from how the tool starts, so that "latest date" stays the latest
     * @param nextRunAt when it next runs by itself, or null
     * @param lastProblem why the latest of those runs could not start, or null
     * @param mine true if it belongs to the person asking
     * @param canChange true if they may change or delete it
     */
    public record Scenario(UUID id, UUID toolId, String name, Map<String, Object> inputs, String owner, boolean shared, LocalDateTime changedAt,
            Schedule schedule, LocalDateTime nextRunAt, String lastProblem, boolean mine, boolean canChange) {
    }

    /** What to store. */
    public record Content(String name, Map<String, Object> inputs, boolean shared, Schedule schedule) {
    }

    /**
     * One that is due.
     *
     * @param nextRunAt proves that nobody else has taken it
     * @param waitingSince when it was first tried, or null if this is the first time
     */
    record Due(UUID id, UUID itemId, String name, String inputs, String owner, String ownerId, String schedule, LocalDateTime nextRunAt, LocalDateTime waitingSince) {
    }

    private record Row(UUID id, UUID itemId, String name, String inputs, String owner, String ownerId, boolean shared, LocalDateTime changedAt, String schedule,
            LocalDateTime nextRunAt, String lastProblem) {
    }

    public ScenarioService(JdbcClient db, ToolService tools, Audit audit, JsonMapper json) {
        this.db = db;
        this.tools = tools;
        this.audit = audit;
        this.json = json;
    }

    /** The user's own scenarios, shared ones and, for those who look after tools, every one that runs by itself. */
    public List<Scenario> list(UUID tool, Authentication user) {
        return db.sql(COLUMNS + "WHERE item_id = :tool AND (owner_id = :user OR shared = 1 OR (next_run_at IS NOT NULL AND :all = 1)) ORDER BY name")
                .param("tool", tool).param("user", Users.person(user).id()).param("all", Users.mayEditTools(user) ? 1 : 0)
                .query(Row.class).list().stream().map(row -> scenario(row, user)).toList();
    }

    private Scenario scenario(Row row, Authentication user) {
        return new Scenario(row.id(), row.itemId(), row.name(), json.readValue(row.inputs(), new TypeReference<Map<String, Object>>() { }), row.owner(), row.shared(), row.changedAt(),
                row.schedule() == null ? null : json.readValue(row.schedule(), Schedule.class), row.nextRunAt(), row.lastProblem(), Users.owns(user, row.ownerId()), mayChange(row, user));
    }

    private static boolean mayChange(Row row, Authentication user) {
        return Users.owns(user, row.ownerId()) || Users.mayEditTools(user);
    }

    @Transactional
    public UUID create(UUID tool, Content content, Authentication user) {
        tools.live(tool);
        UUID id = UUID.randomUUID();
        Person owner = Users.person(user);
        db.sql("INSERT INTO scenario (id, item_id, name, inputs, owner_id, owner, shared, schedule, next_run_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, tool, content.name(), text(content), owner.id(), owner.name(), content.shared(), schedule(content), next(content)).update();
        record("SCENARIO_CREATED", tool, content, user);
        return id;
    }

    @Transactional
    public void change(UUID id, Content content, Authentication user) {
        Row row = changeable(id, user);
        db.sql("""
                UPDATE scenario SET name = ?, inputs = ?, shared = ?, schedule = ?, next_run_at = ?, waiting_since = NULL, last_problem = NULL, changed_at = SYSUTCDATETIME()
                WHERE id = ?""").params(content.name(), text(content), content.shared(), schedule(content), next(content), id).update();
        record("SCENARIO_CHANGED", row.itemId(), content, user);
    }

    @Transactional
    public void delete(UUID id, Authentication user) {
        Row row = changeable(id, user);
        db.sql("DELETE FROM scenario WHERE id = ?").param(id).update();
        audit.record(Users.person(user), "SCENARIO_DELETED", tools.get(row.itemId()).name(), row.name());
    }

    private Row changeable(UUID id, Authentication user) {
        Row row = db.sql(COLUMNS + "WHERE id = ?").param(id).query(Row.class).optional()
                .filter(r -> r.shared() || mayChange(r, user)).orElseThrow(() -> new NoSuchElementException("Scenario not found"));
        if (!mayChange(row, user)) {
            throw new AccessDeniedException("Only its owner can change this scenario");
        }
        return row;
    }

    private void record(String action, UUID tool, Content content, Authentication user) {
        audit.record(Users.person(user), action, tools.get(tool).name(), content.name() + (content.schedule() == null ? "" : ", runs by itself until " + content.schedule().until()));
    }

    private String text(Content content) {
        String text = json.writeValueAsString(content.inputs());
        if (text.length() > MAX_INPUTS) {
            throw new IllegalArgumentException("There are too many choices to store");
        }
        return text;
    }

    private String schedule(Content content) {
        return content.schedule() == null ? null : json.writeValueAsString(content.schedule());
    }

    private static LocalDateTime next(Content content) {
        if (content.schedule() == null) {
            return null;
        }
        content.schedule().check(Instant.now());
        return utc(content.schedule().next(Instant.now()));
    }

    private static LocalDateTime utc(Instant moment) {
        return moment == null ? null : LocalDateTime.ofInstant(moment, ZoneOffset.UTC);
    }

    List<Due> due() {
        return db.sql("SELECT id, item_id, name, inputs, owner, owner_id, schedule, next_run_at, waiting_since FROM scenario WHERE next_run_at <= SYSUTCDATETIME() ORDER BY next_run_at")
                .query(Due.class).list();
    }

    /**
     * Holds a scenario while it is started, so that no other server starts it too. If this server stops, it is due again afterwards.
     *
     * @return false if another server has done so already, or the scenario was changed
     */
    boolean take(Due due, Instant until) {
        return db.sql("UPDATE scenario SET next_run_at = ?, waiting_since = COALESCE(waiting_since, SYSUTCDATETIME()) WHERE id = ? AND next_run_at = ?")
                .params(utc(until), due.id(), due.nextRunAt()).update() == 1;
    }

    /** Tries again at another time. Does nothing if the owner changed the scenario in the meantime. */
    void postpone(Due due, Instant held, Instant until) {
        db.sql("UPDATE scenario SET next_run_at = ? WHERE id = ? AND next_run_at = ?").params(utc(until), due.id(), utc(held)).update();
    }

    /** @param problem why it could not start, or null if it did */
    void finished(Due due, Instant held, Instant next, String problem) {
        db.sql("UPDATE scenario SET next_run_at = ?, waiting_since = NULL, last_problem = ? WHERE id = ? AND next_run_at = ?")
                .params(utc(next), problem == null ? null : problem.substring(0, Math.min(problem.length(), MAX_PROBLEM)), due.id(), utc(held)).update();
    }
}
