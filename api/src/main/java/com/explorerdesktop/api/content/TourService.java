// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lists published tours and remembers how far each person is through them. */
@Service
public class TourService {

    private final JdbcClient db;

    /**
     * A tour that someone can take.
     *
     * @param page path of the page it starts on
     * @param stop the stop they last saw, counted from 0, or null if they have not started it
     */
    public record TourSummary(UUID id, String name, String page, boolean automatic, Integer stop, boolean finished) {
    }

    public TourService(JdbcClient db) {
        this.db = db;
    }

    /**
     * @param seesResults true if they may open the pages about tools, which a tour may lead to
     * @param editor true if they also see tours for admins
     */
    public List<TourSummary> list(String person, boolean seesResults, boolean editor) {
        return db.sql("""
                SELECT i.id, i.name, d.page, d.automatic, s.tour_stop AS stop,
                    CAST(CASE WHEN s.tour_finished_at IS NULL THEN 0 ELSE 1 END AS BIT) AS finished
                FROM item i
                JOIN item_version v ON v.item_id = i.id AND v.stage = 'LIVE'
                CROSS APPLY OPENJSON(v.definition, '$.tour')
                    WITH (page NVARCHAR(400) '$.stops[0].page', automatic BIT '$.automatic', admins_only BIT '$.adminsOnly') d
                LEFT JOIN user_item_state s ON s.item_id = i.id AND s.person_id = :person
                WHERE i.kind = 'TOUR' AND (:editor = 1 OR d.admins_only = 0)
                  AND (:results = 1 OR NOT EXISTS (SELECT 1 FROM OPENJSON(v.definition, '$.tour.stops') WITH (page NVARCHAR(400)) p WHERE p.page LIKE '/tools%' OR p.page LIKE '/runs%'))
                ORDER BY i.name""").param("person", person).param("results", seesResults ? 1 : 0).param("editor", editor ? 1 : 0).query(TourSummary.class).list();
    }

    /** Records the stop someone is at. A tour that was finished once stays finished. */
    @Transactional
    public void progress(UUID id, int stop, boolean finished, String person, boolean seesResults, boolean editor) {
        if (list(person, seesResults, editor).stream().noneMatch(t -> t.id().equals(id))) {
            throw new NoSuchElementException("This tour is not published");
        }
        int ended = finished ? 1 : 0;
        int updated = db.sql("""
                UPDATE user_item_state WITH (UPDLOCK, HOLDLOCK)
                SET tour_stop = ?, tour_finished_at = CASE WHEN ? = 1 THEN SYSUTCDATETIME() ELSE tour_finished_at END
                WHERE person_id = ? AND item_id = ?""").params(stop, ended, person, id).update();
        if (updated == 0) {
            db.sql("""
                    INSERT INTO user_item_state (person_id, item_id, tour_stop, tour_finished_at)
                    VALUES (?, ?, ?, CASE WHEN ? = 1 THEN SYSUTCDATETIME() END)""").params(person, id, stop, ended).update();
        }
    }
}
