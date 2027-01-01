// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Records who changed what. */
@Component
public class Audit {

    private final JdbcClient db;

    public Audit(JdbcClient db) {
        this.db = db;
    }

    public void record(Person actor, String action, String subject, String detail) {
        db.sql("INSERT INTO audit_event (actor_id, actor, action, subject, detail) VALUES (?, ?, ?, ?, ?)")
                .params(actor.id(), actor.name(), action, subject, detail).update();
    }

    /** Records something that happens with every request of a visit, but only once an hour. */
    public void recordVisit(Person actor, String action, String subject, String detail) {
        db.sql("""
                INSERT INTO audit_event (actor_id, actor, action, subject, detail) SELECT :id, :actor, :action, :subject, :detail
                WHERE NOT EXISTS (SELECT 1 FROM audit_event
                    WHERE occurred_at > DATEADD(HOUR, -1, SYSUTCDATETIME()) AND actor_id = :id AND action = :action AND subject = :subject)""")
                .param("id", actor.id()).param("actor", actor.name()).param("action", action).param("subject", subject).param("detail", detail).update();
    }
}
