// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.sources;

import com.explorerdesktop.api.security.ToolEditorOnly;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The data sources that tools can use. The functions configure and publish them; they cannot be changed here. */
@RestController
@ToolEditorOnly
public class DataSourceController {

    private final JdbcClient db;

    /** @param publishedAt when the functions last confirmed this data source */
    public record DataSourceView(String name, String type, String description, boolean sandbox, boolean live, LocalDateTime publishedAt) {
    }

    public DataSourceController(JdbcClient db) {
        this.db = db;
    }

    @GetMapping("/api/data-sources")
    public List<DataSourceView> list() {
        return db.sql("""
                SELECT name, MAX(type) AS type, MAX(description) AS description,
                    CAST(MAX(CASE environment WHEN 'SANDBOX' THEN 1 ELSE 0 END) AS BIT) AS sandbox,
                    CAST(MAX(CASE environment WHEN 'LIVE' THEN 1 ELSE 0 END) AS BIT) AS live, MIN(published_at) AS published_at
                FROM data_source GROUP BY name ORDER BY name""").query(DataSourceView.class).list();
    }
}
