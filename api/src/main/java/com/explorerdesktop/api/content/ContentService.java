// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.common.Person;
import java.time.LocalDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Writes and publishes pages: guides, articles, links, tours, and question and answer guides. The published version stays in place while a draft is edited. */
@Service
public class ContentService {

    private static final String DRAFT = "DRAFT";
    private static final String LIVE = "LIVE";
    private final JdbcClient db;
    private final Audit audit;
    private final JsonMapper json;

    /** An entry in the list for admins. */
    public record ContentSummary(UUID id, ContentKind kind, String name, String description, boolean published, boolean draft,
            String changedBy, LocalDateTime changedAt) {
    }

    /** A published page that anyone can open. {@code url} is set only for a link. */
    public record LibraryEntry(UUID id, ContentKind kind, String name, String description, String url) {
    }

    /** An earlier or current version. */
    public record VersionSummary(int version, String stage, String author, LocalDateTime changedAt) {
    }

    /** Published content, as readers see it. */
    public record Published(ContentKind kind, Content content, LocalDateTime publishedAt) {
    }

    /**
     * The newest version, for editing.
     *
     * @param revision detects simultaneous edits
     * @param problems what stops it from being published
     */
    public record Edition(ContentKind kind, int version, int revision, boolean draft, boolean published, Content content, List<String> problems) {
    }

    private record Row(ContentKind kind, int version, String stage, int revision, String definition, LocalDateTime promotedAt) {
    }

    public ContentService(JdbcClient db, Audit audit, JsonMapper json) {
        this.db = db;
        this.audit = audit;
        this.json = json;
    }

    public List<ContentSummary> list() {
        return db.sql("""
                SELECT i.id, i.kind, i.name, i.description,
                    CAST(MAX(CASE WHEN v.stage = 'LIVE' THEN 1 ELSE 0 END) AS BIT) AS published,
                    CAST(MAX(CASE WHEN v.stage = 'DRAFT' THEN 1 ELSE 0 END) AS BIT) AS draft, l.author AS changed_by, l.changed_at
                FROM item i JOIN item_version v ON v.item_id = i.id
                CROSS APPLY (SELECT TOP (1) author, changed_at FROM item_version WHERE item_id = i.id ORDER BY version DESC) l
                WHERE i.kind IN ('GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR')
                GROUP BY i.id, i.kind, i.name, i.description, l.author, l.changed_at ORDER BY i.name""").query(ContentSummary.class).list();
    }

    /** Everything that is published for people to read. */
    public List<LibraryEntry> library(boolean seesResults, boolean editor) {
        return db.sql("""
                SELECT i.id, i.kind, i.name, i.description, CASE WHEN i.kind = 'LINK' THEN d.url END AS url
                FROM item i JOIN item_version v ON v.item_id = i.id AND v.stage = 'LIVE'
                OUTER APPLY OPENJSON(v.definition) WITH (url NVARCHAR(2000), admins_only BIT '$.tour.adminsOnly') d
                WHERE i.kind IN ('GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR') AND (:editor = 1 OR COALESCE(d.admins_only, 0) = 0)
                  AND (:results = 1 OR :editor = 1 OR NOT EXISTS (SELECT 1 FROM OPENJSON(v.definition, '$.tour.stops') WITH (page NVARCHAR(400)) p WHERE p.page LIKE '/tools%' OR p.page LIKE '/runs%'))
                ORDER BY i.name""").param("results", seesResults ? 1 : 0).param("editor", editor ? 1 : 0).query(LibraryEntry.class).list();
    }

    public List<VersionSummary> versions(UUID id) {
        List<VersionSummary> versions = db.sql("""
                SELECT v.version, v.stage, v.author, COALESCE(v.promoted_at, v.changed_at) AS changed_at
                FROM item i JOIN item_version v ON v.item_id = i.id
                WHERE i.id = ? AND i.kind IN ('GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR') ORDER BY v.version DESC""").param(id).query(VersionSummary.class).list();
        if (versions.isEmpty()) {
            throw new NoSuchElementException("Page not found");
        }
        return versions;
    }

    public Content version(UUID id, int version) {
        return rows(id, version).stream().findFirst().map(this::read)
                .orElseThrow(() -> new NoSuchElementException("Version not found"));
    }

    public Published published(UUID id, boolean editor) {
        return rows(id, null).stream().filter(r -> LIVE.equals(r.stage())).findFirst()
                .map(r -> new Published(r.kind(), read(r), r.promotedAt()))
                .filter(p -> editor || p.content().tour() == null || !p.content().tour().adminsOnly())
                .orElseThrow(() -> new NoSuchElementException("This page is not published"));
    }

    public Edition latest(UUID id) {
        List<Row> rows = rows(id, null);
        if (rows.isEmpty()) {
            throw new NoSuchElementException("Page not found");
        }
        Row latest = rows.getFirst();
        Content content = read(latest);
        return new Edition(latest.kind(), latest.version(), latest.revision(), DRAFT.equals(latest.stage()),
                rows.stream().anyMatch(r -> LIVE.equals(r.stage())), content, content.problems(latest.kind()));
    }

    /** One version of a page. Without a version, the newest one and then the published one, if that is another. */
    private List<Row> rows(UUID id, Integer version) {
        return db.sql("""
                SELECT i.kind, v.version, v.stage, v.revision, v.definition, v.promoted_at
                FROM item i JOIN item_version v ON v.item_id = i.id
                WHERE i.id = :id AND i.kind IN ('GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR') AND (v.version = :version
                  OR (:version IS NULL AND (v.stage = 'LIVE' OR v.version = (SELECT MAX(version) FROM item_version WHERE item_id = i.id))))
                ORDER BY v.version DESC""").param("id", id).param("version", version, java.sql.Types.INTEGER).query(Row.class).list();
    }

    private Content read(Row row) {
        return json.readValue(row.definition(), Content.class);
    }

    @Transactional
    public UUID create(ContentKind kind, String title, Person actor) {
        return create(UUID.randomUUID(), kind, title, actor);
    }

    /** Creates a page with a known id, so that links to it still work after it is moved between environments. */
    @Transactional
    public UUID create(UUID id, ContentKind kind, String title, Person actor) {
        Content content = Content.titled(title);
        db.sql("INSERT INTO item (id, kind, name, description) VALUES (?, ?, ?, '')")
                .params(id, kind.name(), content.title()).update();
        insertDraft(id, 1, content, actor);
        audit.record(actor, kind + "_CREATED", content.title(), null);
        return id;
    }

    private void insertDraft(UUID id, int version, Content content, Person actor) {
        db.sql("INSERT INTO item_version (item_id, version, stage, definition, search_text, author) VALUES (?, ?, 'DRAFT', ?, ?, ?)")
                .params(id, version, json.writeValueAsString(content), content.searchText(), actor.name()).update();
    }

    /** Saves the draft, or starts one if the newest version has been published. */
    @Transactional
    public Edition save(UUID id, int version, int revision, Content content, Person actor) {
        lock(id);
        Edition now = latest(id);
        // The answer to a save can get lost on the way. Sending the same again is then not a conflict.
        if (now.draft() && (now.version() != version || now.revision() != revision) && now.content().equals(content)) {
            return now;
        }
        Edition latest = requireLatest(id, version, revision);
        if (latest.draft()) {
            db.sql("UPDATE item_version SET definition = ?, search_text = ?, revision = revision + 1, author = ?, changed_at = SYSUTCDATETIME() WHERE item_id = ? AND version = ?")
                    .params(json.writeValueAsString(content), content.searchText(), actor.name(), id, version).update();
        } else {
            insertDraft(id, version + 1, content, actor);
        }
        if (!latest.published()) {
            describe(id, content);
        }
        return latest(id);
    }

    @Transactional
    public void publish(UUID id, int version, int revision, Person actor) {
        lock(id);
        Edition latest = requireLatest(id, version, revision);
        if (!latest.draft()) {
            throw new ConflictException("There are no changes to publish");
        }
        if (!latest.problems().isEmpty()) {
            throw new IllegalArgumentException(latest.problems().getFirst());
        }
        retire(id);
        db.sql("""
                UPDATE item_version SET stage = 'LIVE', promoted_by = ?, promoted_at = SYSUTCDATETIME()
                WHERE item_id = ? AND version = ?""").params(actor.name(), id, version).update();
        describe(id, latest.content());
        audit.record(actor, latest.kind() + "_PUBLISHED", latest.content().title(), "Version " + version);
    }

    /** Hides the page from readers and search. Its text is kept. */
    @Transactional
    public void unpublish(UUID id, Person actor) {
        lock(id);
        Published page = published(id, true);
        retire(id);
        audit.record(actor, page.kind() + "_UNPUBLISHED", page.content().title(), null);
    }

    /** Removes a page and all its versions. A published page must be unpublished first. */
    @Transactional
    public void delete(UUID id, Person actor) {
        lock(id);
        Edition latest = latest(id);
        if (latest.published()) {
            throw new ConflictException("Unpublish this page before deleting it");
        }
        audit.record(actor, latest.kind() + "_DELETED", latest.content().title(), null);
        db.sql("DELETE FROM user_item_state WHERE item_id = ?").param(id).update();
        db.sql("DELETE FROM item_version WHERE item_id = ?").param(id).update();
        db.sql("DELETE FROM item WHERE id = ?").param(id).update();
    }

    /** Stops two changes to one page from overlapping. */
    private void lock(UUID id) {
        db.sql("SELECT name FROM item WITH (UPDLOCK, HOLDLOCK) WHERE id = ?").param(id).query(String.class).optional();
    }

    private Edition requireLatest(UUID id, int version, int revision) {
        Edition latest = latest(id);
        if (latest.version() != version || latest.revision() != revision) {
            throw new ConflictException("Someone else changed this page after you opened it");
        }
        return latest;
    }

    private void retire(UUID id) {
        db.sql("UPDATE item_version SET stage = 'RETIRED' WHERE item_id = ? AND stage = 'LIVE'").param(id).update();
    }

    private void describe(UUID id, Content content) {
        db.sql("UPDATE item SET name = ?, description = ? WHERE id = ?").params(content.title(), content.description(), id).update();
    }
}
