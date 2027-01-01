// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/**
 * Opens private in-memory DuckDB databases that cannot download extensions. Settings cannot be bound as parameters;
 * the only one that varies is this process's own directory, which is quoted.
 */
@SuppressWarnings("java:S2077")
final class DuckDb {

    private DuckDb() {
    }

    static Connection open(Path spillDirectory) throws SQLException {
        return open(spillDirectory, false);
    }

    /** @param stream true to read rows as they are needed and not hold them all in memory. Only one query can then be open */
    static Connection open(Path spillDirectory, boolean stream) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("jdbc_stream_results", String.valueOf(stream));
        Connection connection = DriverManager.getConnection("jdbc:duckdb:", properties);
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET autoinstall_known_extensions=false");
            statement.execute("SET autoload_known_extensions=false");
            statement.execute("SET memory_limit='512MB'");
            statement.execute("SET threads=2");
            statement.execute("SET max_temp_directory_size='2GB'");
            statement.execute("SET temp_directory=" + literal(spillDirectory.resolve("spill").toString()));
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    static String literal(String value) {
        return '\'' + value.replace("'", "''") + '\'';
    }
}
