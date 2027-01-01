// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.content.Content;
import com.explorerdesktop.api.content.ContentService;
import com.explorerdesktop.api.content.ContentService.Edition;
import com.explorerdesktop.api.content.ImageService;
import com.explorerdesktop.api.content.ImageService.Image;
import com.explorerdesktop.api.tools.Stage;
import com.explorerdesktop.api.tools.TemplateService;
import com.explorerdesktop.api.tools.TemplateService.Template;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.api.tools.ToolService.ToolSummary;
import com.explorerdesktop.api.tools.ToolService.Version;
import com.explorerdesktop.api.transfer.PackageFile.Entry;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves tools, lists and pages in and out as files. An import only makes drafts: testing, promoting and publishing them stay separate
 * steps for a person.
 */
@Service
public class TransferService {

    private static final int MAX_DETAIL = 1_000;
    private static final String TOOLS_REFUSED = "Only a Tool Admin can move tools and shared lists";
    private static final String PAGES_REFUSED = "Only a Content Admin can move content";
    private final JdbcClient db;
    private final ToolService tools;
    private final ContentService contents;
    private final ImageService images;
    private final TemplateService templates;
    private final PackageFile file;
    private final Audit audit;

    /** What someone may move in and out: tools with shared lists, pages, or both. */
    public record Rights(boolean tools, boolean pages) {

        boolean allow(Kind kind) {
            return kind.isTool() ? tools : pages;
        }
    }

    /** What an import does with an item. */
    public enum Action { CREATE, NEW_DRAFT, REPLACE_DRAFT, UNCHANGED, FAIL }

    /**
     * What happens, or happened, to one item.
     *
     * @param id null if it does not exist yet
     * @param version the draft that holds it
     * @param overwrites true if a draft has changes that are not in the file, which would be lost
     * @param errors what stops the import
     * @param problems what must be put right before the draft can be promoted or published
     */
    public record Outcome(Kind kind, String name, UUID id, Action action, Integer version, Integer revision, boolean overwrites,
            List<String> errors, List<String> problems, List<String> notes) {
    }

    /** The newest version of something that exists. */
    private record Current(UUID id, String name, int version, int next, int revision, boolean draft, String canonical) {
    }

    private record Found(UUID id, String kind, String name) {
    }

    public TransferService(JdbcClient db, ToolService tools, ContentService contents, ImageService images, TemplateService templates, PackageFile file, Audit audit) {
        this.db = db;
        this.tools = tools;
        this.contents = contents;
        this.images = images;
        this.templates = templates;
        this.file = file;
        this.audit = audit;
    }

    /**
     * Writes a package.
     *
     * @param version which version to export if there is one id, or null for the newest
     * @param withLists true to add the shared lists that the tools use
     * @param rights what the user may move
     */
    @Transactional
    public String export(List<UUID> ids, Integer version, boolean withLists, Rights rights, Person actor) {
        if (ids.isEmpty() || (version != null && ids.size() > 1)) {
            throw new IllegalArgumentException("Choose what to export");
        }
        List<PackageItem> items = new ArrayList<>();
        List<UUID> open = new ArrayList<>(new LinkedHashSet<>(ids));
        Set<UUID> done = new HashSet<>();
        for (int i = 0; i < open.size(); i++) {
            if (done.add(open.get(i))) {
                PackageItem item = item(open.get(i), version != null && i == 0 ? version : null, rights);
                items.add(item);
                if (withLists && item.definition() != null) {
                    item.definition().listNames().forEach(name -> find(null, Kind.LIST, name).ifPresent(f -> open.add(f.id())));
                }
            }
        }
        String names = items.stream().map(PackageItem::title).collect(Collectors.joining(", "));
        audit.record(actor, "EXPORTED", items.size() + (items.size() == 1 ? " item" : " items"), names.substring(0, Math.min(names.length(), MAX_DETAIL)));
        return file.write(items);
    }

    private static String refusal(Kind kind) {
        return kind.isTool() ? TOOLS_REFUSED : PAGES_REFUSED;
    }

    private PackageItem item(UUID id, Integer version, Rights rights) {
        Kind kind = db.sql("SELECT kind FROM item WHERE id = ?").param(id).query(String.class).optional().map(Kind::valueOf)
                .orElseThrow(() -> new NoSuchElementException("One of the items does not exist"));
        if (!rights.allow(kind)) {
            throw new AccessDeniedException(refusal(kind));
        }
        if (kind.isTool()) {
            ToolSummary tool = tools.get(id);
            Version chosen = version == null ? tools.latest(id) : tools.version(id, version);
            return new PackageItem(id, kind, chosen.version(), chosen.revision(), tool.name(), tool.description(), chosen.definition(), null, null, files(chosen.definition()));
        }
        Edition latest = contents.latest(id);
        Map<String, String> pictures = new TreeMap<>();
        for (String name : PackageFile.imagesIn(latest.content())) {
            if (images.exists(name)) {
                Image image = images.get(name);
                pictures.put(name, "data:" + image.type() + ";base64," + Base64.getEncoder().encodeToString(image.data().getByteArray()));
            }
        }
        return new PackageItem(id, kind, latest.version(), latest.revision(), null, null, null, latest.content(), pictures, null);
    }

    private Map<String, String> files(ToolDefinition definition) {
        Map<String, String> files = new TreeMap<>();
        definition.steps().stream().filter(step -> step.type() == StepType.DOCUMENT && step.template() != null)
                .forEach(step -> templates.data(step.template().id())
                        .ifPresent(data -> files.put(step.id(), "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(data))));
        return files;
    }

    /**
     * Says what an import would do, without doing it.
     *
     * @param rights what the user may move
     */
    public List<Outcome> check(String text, Rights rights) {
        Set<String> seen = new HashSet<>();
        return file.read(text).stream().map(entry -> plan(entry, seen, rights)).toList();
    }

    /**
     * Imports everything in a package, or nothing if there is an error.
     *
     * @param overwrite true to replace drafts that have changes which are not in the file
     * @param rights what the user may move
     */
    @Transactional
    public List<Outcome> load(String text, boolean overwrite, Rights rights, Person actor) {
        List<Entry> entries = file.read(text);
        Set<String> seen = new HashSet<>();
        List<Outcome> plans = entries.stream().map(entry -> plan(entry, seen, rights)).toList();
        for (Outcome plan : plans) {
            if (!plan.errors().isEmpty()) {
                throw new IllegalArgumentException(plan.name() + ": " + String.join(". ", plan.errors()));
            }
            if (plan.overwrites() && !overwrite) {
                throw new ConflictException("The draft of '" + plan.name() + "' has changes that are not in this file. Confirm that they can be replaced.");
            }
        }
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < plans.size(); i++) {
            ids.add(apply(entries.get(i), plans.get(i), actor));
        }
        List<Outcome> results = new ArrayList<>();
        for (int i = 0; i < plans.size(); i++) {
            Outcome plan = plans.get(i);
            Current now = current(new Found(ids.get(i), plan.kind().name(), plan.name()));
            // Lists that came with a tool exist only now, so the problems are looked up again.
            results.add(new Outcome(plan.kind(), plan.name(), now.id(), plan.action(), now.version(), now.revision(), plan.overwrites(), List.of(),
                    problems(entries.get(i)), plan.notes()));
        }
        return results;
    }

    private Outcome plan(Entry entry, Set<String> seen, Rights rights) {
        PackageItem item = entry.item();
        List<String> errors = new ArrayList<>(entry.errors());
        if (item != null && item.kind() != null && !rights.allow(item.kind())) {
            errors.add(refusal(item.kind()));
        }
        if (item == null || !errors.isEmpty()) {
            return new Outcome(item == null ? null : item.kind(), entry.label(), null, Action.FAIL, null, null, false, errors, List.of(), List.of());
        }
        Optional<Found> found = find(item.id(), item.kind(), item.title());
        if (found.filter(f -> !f.kind().equals(item.kind().name())).isPresent()) {
            errors.add("Its id belongs to something of another kind. Leave out the id to create a new one");
        }
        if (!seen.add(found.map(f -> f.id().toString()).orElse(item.kind() + " " + item.title().toLowerCase(java.util.Locale.ROOT)))) {
            errors.add("It is in the file twice");
        }
        if (!errors.isEmpty()) {
            return new Outcome(item.kind(), entry.label(), null, Action.FAIL, null, null, false, errors, List.of(), List.of());
        }
        List<String> notes = new ArrayList<>();
        entry.missing().stream().filter(name -> !images.exists(name)).forEach(name -> notes.add("The picture '" + name + "' is not in the file"));
        if (found.isEmpty()) {
            return new Outcome(item.kind(), entry.label(), null, Action.CREATE, 1, null, false, errors, problems(entry), notes);
        }
        Current current = current(found.get());
        if (item.kind().isTool()) {
            noteFixedParts(item, tools.get(current.id()), notes);
        }
        boolean same = current.canonical().equals(PackageFile.canonical(item.kind().isTool() ? item.definition() : item.content()));
        boolean fromHere = item.version() != null && item.version() == current.version();
        if (!same && !current.draft() && item.version() != null && !fromHere) {
            notes.add("The file came from version %d, and the newest here is version %d".formatted(item.version(), current.version()));
        }
        boolean overwrites = !same && current.draft() && !(fromHere && item.revision() != null && item.revision() == current.revision());
        Action change = current.draft() ? Action.REPLACE_DRAFT : Action.NEW_DRAFT;
        return new Outcome(item.kind(), entry.label(), current.id(), same ? Action.UNCHANGED : change,
                same || current.draft() ? current.version() : current.next(), null, overwrites, errors, problems(entry), notes);
    }

    /** Names are how tools find lists, and they are not versioned, so an import leaves them alone. */
    private static void noteFixedParts(PackageItem item, ToolSummary tool, List<String> notes) {
        if (!tool.name().equals(item.title())) {
            notes.add("It keeps its name here, '" + tool.name() + "'");
        }
        if (item.description() != null && !tool.description().equals(item.description().trim())) {
            notes.add("Its description here stays as it is");
        }
    }

    private List<String> problems(Entry entry) {
        PackageItem item = entry.item();
        Map<String, Template> brought = entry.files().stream().map(TemplateService::read).collect(Collectors.toMap(Template::id, t -> t, (a, b) -> a));
        return item.kind().isTool() ? tools.problems(item.definition(), Stage.SANDBOX.environment(), brought) : item.content().problems(item.kind().asContent());
    }

    private Optional<Found> find(UUID id, Kind kind, String name) {
        return db.sql("""
                SELECT TOP (1) id, kind, name FROM item
                WHERE id = TRY_CAST(:id AS UNIQUEIDENTIFIER) OR (kind = :kind AND name = :name)
                ORDER BY CASE WHEN id = TRY_CAST(:id AS UNIQUEIDENTIFIER) THEN 0 ELSE 1 END""")
                .param("id", id == null ? "" : id.toString()).param("kind", kind.name()).param("name", name).query(Found.class).optional();
    }

    private Current current(Found found) {
        if (Kind.valueOf(found.kind()).isTool()) {
            Version latest = tools.latest(found.id());
            // What was cancelled is not here any more, so a file with the same content is a change.
            String canonical = latest.stage() == Stage.CANCELLED ? "" : PackageFile.canonical(latest.definition());
            return new Current(found.id(), found.name(), latest.version(), tools.nextVersion(found.id()), latest.revision(), latest.stage() == Stage.DRAFT, canonical);
        }
        Edition latest = contents.latest(found.id());
        return new Current(found.id(), found.name(), latest.version(), latest.version() + 1, latest.revision(), latest.draft(), PackageFile.canonical(latest.content()));
    }

    private UUID apply(Entry entry, Outcome plan, Person actor) {
        if (plan.action() == Action.UNCHANGED) {
            return plan.id();
        }
        PackageItem item = entry.item();
        entry.images().forEach(data -> images.add(data, actor));
        entry.files().forEach(data -> templates.add(data, actor));
        UUID id = plan.id() == null ? Optional.ofNullable(item.id()).orElseGet(UUID::randomUUID) : plan.id();
        if (item.kind().isTool()) {
            applyTool(id, item, plan.action(), actor);
        } else {
            applyPage(id, item, plan.action(), actor);
        }
        audit.record(actor, "IMPORTED", plan.name(), item.kind() + " version " + plan.version());
        return id;
    }

    private void applyTool(UUID id, PackageItem item, Action action, Person actor) {
        ToolDefinition definition = item.definition();
        if (action == Action.CREATE) {
            tools.create(id, item.kind().asTool(), item.title(), item.description() == null ? "" : item.description().trim(), actor);
        } else if (action == Action.NEW_DRAFT) {
            tools.newDraft(id, tools.latest(id).version(), actor);
        }
        Version draft = tools.latest(id);
        tools.save(id, draft.version(), draft.revision(), definition, actor);
    }

    private void applyPage(UUID id, PackageItem item, Action action, Person actor) {
        Content content = item.content();
        if (action == Action.CREATE) {
            contents.create(id, item.kind().asContent(), content.title(), actor);
        }
        Edition latest = contents.latest(id);
        contents.save(id, latest.version(), latest.revision(), content, actor);
    }
}
