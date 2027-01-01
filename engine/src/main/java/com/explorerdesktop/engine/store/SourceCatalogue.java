// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.store;

import com.explorerdesktop.engine.step.DataSources;
import java.util.List;
import javax.sql.DataSource;
import tools.jackson.databind.json.JsonMapper;

/** Tells the application server which data sources exist, without where they are or how to sign in to them. */
public final class SourceCatalogue {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Database db;

    private record Row(String name, String environment, String type, String description) {
    }

    public SourceCatalogue(DataSource dataSource) {
        this.db = new Database(dataSource);
    }

    /** Replaces the catalogue in one statement, so readers never see part of it. */
    public void publish(List<DataSources.Entry> entries) {
        List<Row> rows = entries.stream().flatMap(e -> e.environments().stream().distinct().map(environment -> new Row(e.name(), environment,
                e.type().name(), e.description() == null ? "" : e.description()))).toList();
        db.update("""
                MERGE data_source WITH (HOLDLOCK) AS known
                USING (SELECT name, environment, type, LEFT(description, 500) AS description FROM OPENJSON(?) WITH (
                    name VARCHAR(40), environment VARCHAR(10), type VARCHAR(20), description NVARCHAR(MAX))) AS found
                ON known.name = found.name AND known.environment = found.environment
                WHEN MATCHED THEN UPDATE SET type = found.type, description = found.description, published_at = SYSUTCDATETIME()
                WHEN NOT MATCHED THEN INSERT (name, environment, type, description) VALUES (found.name, found.environment, found.type, found.description)
                WHEN NOT MATCHED BY SOURCE THEN DELETE;""", JSON.writeValueAsString(rows));
    }
}
