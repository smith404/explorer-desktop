// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.tools;

import com.explorerdesktop.api.common.AppProperties;
import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.tools.TemplateService.Template;
import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.store.ListStore;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates, edits and promotes tools. */
@Service
public class ToolService {

    private static final String SUMMARY = """
            SELECT i.id, i.kind, i.name, i.description, v.version AS live_version
            FROM item i LEFT JOIN item_version v ON v.item_id = i.id AND v.stage = 'LIVE'
            """;
    private final JdbcClient db;
    private final Audit audit;
    private final ListStore lists;
    private final TemplateService templates;
    private final boolean secondPerson;

    /** A tool in the catalogue. {@code liveVersion} is null until it is first made live. */
    public record ToolSummary(UUID id, ItemKind kind, String name, String description, Integer liveVersion) {
    }

    /** A version without its definition. */
    public record VersionSummary(int version, Stage stage, String author, LocalDateTime createdAt, String promotedBy,
            LocalDateTime promotedAt) {
    }

    /** A version with its definition. {@code revision} detects simultaneous edits. */
    public record Version(int version, Stage stage, int revision, ToolDefinition definition) {
    }

    private record VersionRow(int version, String stage, int revision, String definition) {
    }

    public ToolService(JdbcClient db, Audit audit, ListStore lists, TemplateService templates, AppProperties app) {
        this.secondPerson = app.release().secondPerson();
        this.db = db;
        this.lists = lists;
        this.templates = templates;
        this.audit = audit;
    }

    public List<ToolSummary> list(ItemKind kind, boolean includeUnreleased) {
        return db.sql(SUMMARY + "WHERE i.kind = :kind AND (v.version IS NOT NULL OR :all = 1) ORDER BY i.name")
                .param("kind", kind.name()).param("all", includeUnreleased ? 1 : 0).query(ToolSummary.class).list();
    }

    public ToolSummary get(UUID id) {
        return db.sql(SUMMARY + "WHERE i.id = ? AND i.kind IN ('TOOL', 'LIST')").param(id).query(ToolSummary.class).optional()
                .orElseThrow(() -> new NoSuchElementException("Tool not found"));
    }

    public List<VersionSummary> versions(UUID id) {
        return db.sql("""
                SELECT version, stage, author, created_at, promoted_by, promoted_at
                FROM item_version WHERE item_id = ? ORDER BY version DESC""").param(id).query(VersionSummary.class).list();
    }

    public Version version(UUID id, int version) {
        get(id);
        return db.sql("SELECT version, stage, revision, definition FROM item_version WHERE item_id = ? AND version = ?")
                .params(id, version).query(VersionRow.class).optional().map(ToolService::toVersion)
                .orElseThrow(() -> new NoSuchElementException("Version not found"));
    }

    /** The newest version that was not cancelled, or the newest of all if every one was. */
    public Version latest(UUID id) {
        List<VersionSummary> all = versions(id);
        return version(id, all.stream().filter(v -> v.stage() != Stage.CANCELLED).findFirst().orElseGet(all::getFirst).version());
    }

    public int nextVersion(UUID id) {
        return versions(id).getFirst().version() + 1;
    }

    public Version live(UUID id) {
        get(id);
        return db.sql("SELECT version, stage, revision, definition FROM item_version WHERE item_id = ? AND stage = 'LIVE'")
                .param(id).query(VersionRow.class).optional().map(ToolService::toVersion)
                .orElseThrow(() -> new NoSuchElementException("This tool is not in production yet"));
    }

    private static Version toVersion(VersionRow row) {
        return new Version(row.version(), Stage.valueOf(row.stage()), row.revision(), ToolDefinition.fromJson(row.definition()));
    }

    @Transactional
    public UUID create(ItemKind kind, String name, String description, Person actor) {
        return create(UUID.randomUUID(), kind, name, description, actor);
    }

    /** Creates a tool with a known id, so that links to it still work after it is moved between environments. */
    @Transactional
    public UUID create(UUID id, ItemKind kind, String name, String description, Person actor) {
        db.sql("INSERT INTO item (id, kind, name, description) VALUES (?, ?, ?, ?)")
                .params(id, kind.name(), name, description).update();
        insertDraft(id, 1, kind == ItemKind.LIST ? ToolDefinition.emptyList() : ToolDefinition.empty(), actor);
        audit.record(actor, kind + "_CREATED", name, null);
        return id;
    }

    /** Starts a new draft from an existing version. */
    @Transactional
    public int newDraft(UUID id, int from, Person actor) {
        hold(id);
        Version source = version(id, from);
        if (versions(id).stream().anyMatch(v -> v.stage() == Stage.DRAFT)) {
            throw new ConflictException("This tool already has a version in development");
        }
        int next = nextVersion(id);
        insertDraft(id, next, source.definition(), actor);
        audit.record(actor, "DRAFT_CREATED", get(id).name(), "Version " + next + " from " + from);
        return next;
    }

    private void insertDraft(UUID id, int version, ToolDefinition definition, Person actor) {
        db.sql("INSERT INTO item_version (item_id, version, stage, definition, author) VALUES (?, ?, 'DRAFT', ?, ?)")
                .params(id, version, definition.toJson(), actor.name()).update();
        addEditor(id, version, actor);
    }

    private void addEditor(UUID id, int version, Person person) {
        db.sql("""
                INSERT INTO version_editor (item_id, version, person_id)
                SELECT ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM version_editor WHERE item_id = ? AND version = ? AND person_id = ?)""")
                .params(id, version, person.id(), id, version, person.id()).update();
    }

    /**
     * Saves a draft, even an incomplete one.
     *
     * @return the revision to continue from
     */
    @Transactional
    public int save(UUID id, int version, int revision, ToolDefinition definition, Person actor) {
        // What is moved to test must be what was checked for it, so nobody saves in between.
        hold(id);
        if ((definition.list() != null) != (get(id).kind() == ItemKind.LIST)) {
            throw new IllegalArgumentException("Only shared lists can have list settings");
        }
        int changed = db.sql("""
                UPDATE item_version SET definition = ?, revision = revision + 1, changed_at = SYSUTCDATETIME()
                WHERE item_id = ? AND version = ? AND revision = ? AND stage = 'DRAFT'""")
                .params(definition.toJson(), id, version, revision).update();
        if (changed == 0) {
            return savedBefore(version(id, version), definition);
        }
        addEditor(id, version, actor);
        return revision + 1;
    }

    /** The answer to a save can get lost on the way. Sending the same again is then not a conflict. */
    private static int savedBefore(Version stored, ToolDefinition definition) {
        if (stored.stage() != Stage.DRAFT) {
            throw new ConflictException("Only the version in development can be changed");
        }
        if (!stored.definition().toJson().equals(definition.toJson())) {
            throw new ConflictException("Someone else changed this version after you opened it");
        }
        return stored.revision();
    }

    /** Moves a version to the sandbox or live, in place of the version that is there. */
    @Transactional
    public void promote(UUID id, int version, Stage target, Person actor) {
        hold(id);
        Version current = version(id, version);
        requireAllowedMove(id, current, target);
        requireSecondPerson(id, current, target, actor);
        List<String> problems = problems(current.definition(), target.environment());
        if (!problems.isEmpty()) {
            throw new ConflictException(String.join(". ", problems));
        }
        // Only a version that was in production may go back there without a second person, so one replaced in test is given up.
        Stage replaced = target == Stage.LIVE ? Stage.RETIRED : Stage.CANCELLED;
        db.sql("UPDATE item_version SET stage = ? WHERE item_id = ? AND stage = ?").params(replaced.name(), id, target.name()).update();
        db.sql("""
                UPDATE item_version SET stage = ?, promoted_by = ?, promoted_at = SYSUTCDATETIME()
                WHERE item_id = ? AND version = ?""").params(target.name(), actor.name(), id, version).update();
        audit.record(actor, "PROMOTED_" + target, get(id).name(), "Version " + version + " from " + current.stage());
    }

    /** Gives up a version that has not reached production, which makes room for another. Its test runs are kept. */
    @Transactional
    public void cancel(UUID id, int version, Person actor) {
        hold(id);
        Stage stage = version(id, version).stage();
        if (stage != Stage.DRAFT && stage != Stage.SANDBOX) {
            throw new ConflictException("Only a version in development or test can be cancelled. This one is " + stage.state);
        }
        db.sql("UPDATE item_version SET stage = 'CANCELLED' WHERE item_id = ? AND version = ?").params(id, version).update();
        audit.record(actor, "VERSION_CANCELLED", get(id).name(), "Version " + version + " that was " + stage.state);
    }

    /** Holding the item row stops two moves of one tool's versions from overlapping. */
    private void hold(UUID id) {
        db.sql("SELECT name FROM item WITH (UPDLOCK, HOLDLOCK) WHERE id = ?").param(id).query(String.class).optional()
                .orElseThrow(() -> new NoSuchElementException("Tool not found"));
    }

    private void requireAllowedMove(UUID id, Version current, Stage target) {
        boolean allowed = switch (target) {
            case SANDBOX -> current.stage() == Stage.DRAFT;
            case LIVE -> current.stage() == Stage.SANDBOX || current.stage() == Stage.RETIRED;
            case DRAFT, RETIRED, CANCELLED -> false;
        };
        if (!allowed) {
            throw new ConflictException("A version that is %s cannot be put %s".formatted(current.stage().state, target.state));
        }
        if (target == Stage.LIVE && !current.definition().steps().isEmpty() && !hasPassedInSandbox(id, current.version())) {
            throw new ConflictException("Run this version successfully in test first");
        }
        if (current.stage() == Stage.SANDBOX && current.definition().list() != null) {
            // Reading the choices also checks that the chosen columns exist.
            lists.current(get(id).name(), Stage.SANDBOX.name()).filter(items -> !items.isEmpty())
                    .orElseThrow(() -> new ConflictException("The list has no values in test"));
        }
    }

    /** Going back to a version that was released before needs nobody else, because that can be urgent. */
    private void requireSecondPerson(UUID id, Version current, Stage target, Person actor) {
        if (secondPerson && target == Stage.LIVE && current.stage() == Stage.SANDBOX && db.sql(
                "SELECT COUNT(*) FROM version_editor WHERE item_id = ? AND version = ? AND person_id = ?").params(id, current.version(), actor.id()).query(Integer.class).single() > 0) {
            throw new ConflictException("You changed this version, so someone else must put it in production");
        }
    }

    private boolean hasPassedInSandbox(UUID id, int version) {
        return db.sql("""
                SELECT COUNT(*) FROM run r JOIN item_version v ON v.item_id = r.item_id AND v.version = r.version
                WHERE r.item_id = ? AND r.version = ? AND r.status = 'SUCCEEDED' AND r.environment = 'SANDBOX'
                  AND CAST(r.definition AS NVARCHAR(MAX)) = v.definition""").params(id, version).query(Integer.class).single() > 0;
    }

    /** Problems that would stop a definition from running in an environment. */
    public List<String> problems(ToolDefinition definition, String environment) {
        return problems(definition, environment, Map.of());
    }

    /** @param brought templates of documents that are about to be stored, by id */
    public List<String> problems(ToolDefinition definition, String environment, Map<String, Template> brought) {
        List<String> problems = DefinitionValidator.problems(definition);
        problems.addAll(templates.problems(definition, brought));
        for (StepSpec step : definition.steps()) {
            if (step.type() != null && step.type().needsConnection() && step.connection() != null) {
                checkSource(step, environment, problems);
            }
        }
        definition.listNames().stream().filter(name -> lists.find(name, environment).isEmpty())
                .forEach(name -> problems.add("List '%s' is not in %s yet".formatted(name, Stage.dataLabel(environment))));
        return problems;
    }

    private void checkSource(StepSpec step, String environment, List<String> problems) {
        String expected = switch (step.type()) {
            case DAX -> "ANALYSIS_SERVICES";
            case STORAGE -> "STORAGE";
            default -> "SQLSERVER";
        };
        String type = db.sql("SELECT type FROM data_source WHERE name = ? AND environment = ?")
                .params(step.connection(), environment).query(String.class).optional().orElse(null);
        if (type == null) {
            problems.add("Data source '%s' is not set up for %s".formatted(step.connection(), Stage.dataLabel(environment)));
        } else if (!type.equals(expected)) {
            problems.add("Data source '%s' is the wrong type for step '%s'".formatted(step.connection(), step.id()));
        }
    }
}
