// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Explains package files to whoever writes them, with the data sources and lists that this environment has. */
@Component
class AgentInstructions {

    private static final String DESCRIBED = "- `%s` (%s): %s%n";
    private static final String PAGES_ONLY = "Not shown. The person you work for can import guides, articles, question and answer guides, links and tours, but not tools or shared lists.";
    private static final String TOOLS_ONLY = "- The person you work for can import tools and shared lists, but not guides, articles, question and answer guides, links or tours.\n";
    private final JdbcClient db;
    private final String guide = read("transfer/instructions.md");
    private final String schema = read("transfer/schema.json");

    private record Described(String name, String detail, String description) {
    }

    AgentInstructions(JdbcClient db) {
        this.db = db;
    }

    String schema() {
        return schema;
    }

    /**
     * The instructions for someone's program.
     *
     * @param tools false for someone who may not build tools, and so may not know the names of data sources
     * @param pages false for someone who may not write content
     */
    String text(boolean tools, boolean pages) {
        String text = guide.replace("{{LIMITS}}", pages ? "" : TOOLS_ONLY);
        if (!tools) {
            return text.replace("{{DATA_SOURCES}}", PAGES_ONLY).replace("{{LISTS}}", PAGES_ONLY).replace("{{SCHEMA}}", schema.strip());
        }
        return text.replace("{{DATA_SOURCES}}", described("""
                SELECT name, CONCAT(MIN(type), ', ', LOWER(STRING_AGG(environment, ' and '))) AS detail, MIN(description) AS description
                FROM data_source GROUP BY name ORDER BY name""", "None have been published yet."))
                .replace("{{LISTS}}", described("""
                SELECT i.name, CASE WHEN EXISTS (SELECT 1 FROM item_version v WHERE v.item_id = i.id AND v.stage = 'LIVE') THEN 'live' ELSE 'not live' END AS detail,
                    i.description FROM item i WHERE i.kind = 'LIST' ORDER BY i.name""", "There are none yet."))
                .replace("{{SCHEMA}}", schema.strip());
    }

    private String described(String query, String none) {
        StringBuilder lines = new StringBuilder();
        db.sql(query).query(Described.class).list()
                .forEach(d -> lines.append(DESCRIBED.formatted(d.name(), d.detail(), d.description().replaceAll("\\s+", " "))));
        return lines.isEmpty() ? none : lines.toString().stripTrailing();
    }

    private static String read(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
