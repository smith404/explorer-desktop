// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.ConflictException;
import com.explorerdesktop.api.runs.RunService.RunSummary;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.security.Users;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What people write beside a run, and whether they accept its results. Nothing here is ever changed or removed. */
@Service
public class RunNotes {

    private final JdbcClient db;
    private final RunService runs;
    private final Audit audit;

    /** A plain note, or a decision about the results. */
    public enum Kind { NOTE, SIGNED_OFF, SENT_BACK }

    /** Something that someone wrote. */
    public record Note(Kind kind, String body, String author, LocalDateTime writtenAt) {
    }

    public RunNotes(JdbcClient db, RunService runs, Audit audit) {
        this.db = db;
        this.runs = runs;
        this.audit = audit;
    }

    public List<Note> of(UUID run) {
        return db.sql("SELECT kind, body, author, written_at FROM run_note WHERE run_id = ? ORDER BY id").param(run).query(Note.class).list();
    }

    /** Results are accepted by someone other than the person who made them, and only where others can see them. */
    static boolean canDecide(RunSummary run, Authentication user) {
        return Users.mayRun(user) && "SUCCEEDED".equals(run.status()) && !run.privateRun() && !Users.owns(user, run.ownerId());
    }

    @Transactional
    public void write(RunSummary run, Kind kind, String body, Authentication user) {
        if (kind != Kind.NOTE && !"SUCCEEDED".equals(run.status())) {
            throw new ConflictException("Only a run that succeeded can be signed off or sent back");
        }
        if (kind != Kind.NOTE && runs.lockForDecision(run.id()).privateRun()) {
            throw new ConflictException("A private run cannot be signed off or sent back");
        }
        if (kind != Kind.NOTE && !canDecide(run, user)) {
            throw new AccessDeniedException("Someone other than the person who ran it must sign it off");
        }
        if (body.isEmpty() && (kind != Kind.SIGNED_OFF || !(run.outcome() == null || "PASSED".equals(run.outcome())))) {
            throw new IllegalArgumentException(kind == Kind.SIGNED_OFF ? "Say why this can be signed off although not every limit was met" : "Write something first");
        }
        Person author = Users.person(user);
        db.sql("INSERT INTO run_note (run_id, kind, body, author_id, author) VALUES (?, ?, ?, ?, ?)")
                .params(run.id(), kind.name(), body, author.id(), author.name()).update();
        if (kind != Kind.NOTE) {
            audit.record(author, "RUN_" + kind, run.id().toString(), run.toolName());
        }
    }
}
