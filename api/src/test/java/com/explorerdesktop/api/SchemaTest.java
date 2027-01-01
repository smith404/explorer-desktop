// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.api.common.Schema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

/** Gives the parts of the application the rights that they have in Azure, with the scripts that are used there, and tries them. */
class SchemaTest {

    private static final MSSQLServerContainer SQL = new MSSQLServerContainer(LocalImages.of("mcr.microsoft.com/mssql/server")).acceptLicense();

    private static String url;

    @BeforeAll
    static void start() throws Exception {
        SQL.start();
        try (Connection admin = DriverManager.getConnection(SQL.getJdbcUrl(), SQL.getUsername(), SQL.getPassword()); Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE explorer");
        }
        url = SQL.getJdbcUrl() + ";databaseName=explorer";
        for (String name : new String[] {"schema", "api", "functions", "sources"}) {
            as("sa", "CREATE LOGIN [explorer-%s] WITH PASSWORD = '%s'".formatted(name, SQL.getPassword()));
        }
        // Local users cannot come from Entra ID. Everything else is as in Azure.
        as("sa", script("database-users.sql").replaceAll("\\[(.*?)\\] FROM EXTERNAL PROVIDER", "[$1] FOR LOGIN [$1]"));
        Schema.migrate(url, "explorer-schema", SQL.getPassword());
        as("sa", script("database-access.sql"));
    }

    @AfterAll
    static void stop() {
        SQL.stop();
    }

    private static String script(String name) throws IOException {
        return Files.readString(Path.of("../infra", name));
    }

    private static void as(String user, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, user, SQL.getPassword()); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void refused(String part, String sql) {
        assertThatThrownBy(() -> as("explorer-" + part, sql)).as(sql).isInstanceOf(SQLException.class).hasMessageContaining("permission");
    }

    @Test
    void theServerCanAddToTheAuditButNotChangeIt() {
        assertThatCode(() -> as("explorer-api", "INSERT INTO audit_event (actor_id, actor, action, subject) VALUES ('1', 'sam', 'X', 'y'); SELECT * FROM audit_event")).doesNotThrowAnyException();
        assertThatCode(() -> as("explorer-api", "INSERT INTO item (id, kind, name, description) VALUES (NEWID(), 'TOOL', 'a', ''); DELETE FROM item")).doesNotThrowAnyException();
        refused("api", "UPDATE audit_event SET actor = 'ann'");
        refused("api", "DELETE FROM audit_event");
        refused("api", "DELETE FROM run_note");
        refused("api", "TRUNCATE TABLE audit_event");
        refused("api", "ALTER TABLE item ADD extra INT");
        refused("api", "DELETE FROM flyway_schema_history");
    }

    @Test
    void theOthersOnlyReachWhatTheyNeed() {
        refused("functions", "SELECT * FROM audit_event");
        refused("functions", "UPDATE item_version SET definition = '{}'");
        refused("sources", "SELECT * FROM run");
    }

    @Test
    void theServerOnlyChecksThatTheTablesAreUpToDate() {
        Flyway server = Flyway.configure().dataSource(url, "explorer-api", SQL.getPassword()).load();
        assertThatCode(server::validate).doesNotThrowAnyException();
        assertThat(server.info().pending()).isEmpty();
        Flyway newer = Flyway.configure().dataSource(url, "explorer-api", SQL.getPassword()).locations("classpath:db/migration", "classpath:db/newer").load();
        assertThatThrownBy(newer::validate).isInstanceOf(FlywayException.class).hasMessageContaining("not applied");
    }
}
