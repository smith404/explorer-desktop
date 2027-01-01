// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.search;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Finds tools, everything that has been written, and system pages that the user may open. */
@Service
public class SearchService {

    private static final int MAX_RESULTS = 30;
    /**
     * Every word must appear somewhere. A name that is exactly what was typed comes first. Words in the name count most, then keywords, description and text. The patterns
     * are passed in as a JSON list. Tool Admins also find lists, and tools that are not live yet.
     */
    private static final String FIND = """
            SELECT TOP (:limit) i.id, i.kind, i.name, i.description, v.version AS live_version, d.url, d.body, m.score + n.score AS score
            FROM item i
            LEFT JOIN item_version v ON v.item_id = i.id AND v.stage = 'LIVE'
            OUTER APPLY (
                SELECT url, v.search_text AS body, keywords, admins_only
                FROM OPENJSON(v.definition) WITH (url NVARCHAR(2000), keywords NVARCHAR(500), admins_only BIT '$.tour.adminsOnly')
                WHERE i.kind IN ('GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR')
            ) d
            CROSS APPLY (
                SELECT MIN(s.score) AS weakest, SUM(s.score) AS score
                FROM (
                    SELECT CASE
                        WHEN CONCAT(' ', i.name) LIKE CONCAT('% ', p.word, '%') COLLATE Latin1_General_100_CI_AI ESCAPE '\\' THEN 8
                        WHEN i.name LIKE CONCAT('%', p.word, '%') COLLATE Latin1_General_100_CI_AI ESCAPE '\\' THEN 5
                        WHEN d.keywords LIKE CONCAT('%', p.word, '%') COLLATE Latin1_General_100_CI_AI ESCAPE '\\' THEN 4
                        WHEN i.description LIKE CONCAT('%', p.word, '%') COLLATE Latin1_General_100_CI_AI ESCAPE '\\' THEN 2
                        WHEN d.body LIKE CONCAT('%', p.word, '%') COLLATE Latin1_General_100_CI_AI ESCAPE '\\' THEN 1
                        ELSE 0 END AS score
                    FROM (SELECT CAST(value AS NVARCHAR(200)) AS word FROM OPENJSON(:words)) p
                ) s
            ) m
            CROSS APPLY (
                SELECT CASE WHEN i.name = :phrase COLLATE Latin1_General_100_CI_AI THEN 100
                    WHEN i.name LIKE CONCAT(:start, '%') COLLATE Latin1_General_100_CI_AI ESCAPE '\\' THEN 10 ELSE 0 END AS score
            ) n
            WHERE m.weakest > 0 AND (:editor = 1 OR COALESCE(d.admins_only, 0) = 0)
              AND (:results = 1 OR :editor = 1 OR NOT EXISTS (SELECT 1 FROM OPENJSON(v.definition, '$.tour.stops') WITH (page NVARCHAR(400)) p WHERE p.page LIKE '/tools%' OR p.page LIKE '/runs%'))
              AND ((v.version IS NOT NULL AND (i.kind <> 'TOOL' OR :results = 1) AND i.kind IN ('TOOL', 'GUIDE', 'ARTICLE', 'QUESTIONS', 'LINK', 'TOUR')) OR (:tools = 1 AND i.kind IN ('TOOL', 'LIST')))
            ORDER BY score DESC, i.name""";
    private final JdbcClient db;
    private final JsonMapper json;

    /**
     * Something found.
     *
     * @param link a path in this application, or a full address when {@code kind} is LINK
     */
    public record Hit(String kind, String name, String description, String link) {
    }

    private record Found(UUID id, String kind, String name, String description, Integer liveVersion, String url, String body, int score) {
    }

    private record Ranked(int score, Hit hit) {
    }

    public SearchService(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    /**
     * Finds what the user may open.
     *
     * @param seesResults true if the user may open tools
     * @param editsTools true if the user may build tools
     * @param editsContent true if the user may write content
     */
    public List<Hit> search(String query, boolean seesResults, boolean editsTools, boolean editsContent) {
        List<String> terms = SearchTerms.parse(query);
        if (terms.isEmpty()) {
            return List.of();
        }
        String phrase = query.trim();
        Stream<Ranked> items = db.sql(FIND).param("limit", MAX_RESULTS).param("results", seesResults ? 1 : 0).param("tools", editsTools ? 1 : 0).param("editor", editsTools || editsContent ? 1 : 0)
                .param("phrase", phrase).param("start", SearchTerms.escape(phrase))
                .param("words", json.writeValueAsString(terms.stream().map(SearchTerms::escape).toList()))
                .query(Found.class).list().stream().map(f -> new Ranked(f.score(), hit(f, terms)));
        Stream<Ranked> pages = Arrays.stream(SystemPage.values()).filter(p -> p.opensFor(seesResults, editsTools, editsContent))
                .map(p -> new Ranked(SearchTerms.score(phrase, terms, p), new Hit("PAGE", p.title, p.description, p.path)));
        return Stream.concat(items, pages).filter(r -> r.score() > 0).sorted(Comparator.comparingInt(Ranked::score).reversed())
                .limit(MAX_RESULTS).map(Ranked::hit).toList();
    }

    private static Hit hit(Found found, List<String> terms) {
        String link = switch (found.kind()) {
            case "LINK" -> found.url();
            case "LIST" -> "/lists/" + found.id();
            case "TOOL" -> "/tools/" + found.id() + (found.liveVersion() == null ? "/design/latest" : "");
            default -> "/content/" + found.id();
        };
        String snippet = found.description().isBlank() ? SearchTerms.snippet(found.body(), terms) : null;
        return new Hit(found.kind(), found.name(), snippet == null ? found.description() : snippet, link);
    }
}
