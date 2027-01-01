// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Refuses a SQL Server account that could change anything, so that a mistake in setting up an account cannot let a tool
 * write. It asks the server what the account may do on the server itself, and in every database that the account can open.
 */
final class ReadOnlyCheck {

    private static final Duration REPEAT_AFTER = Duration.ofMinutes(10);
    /** Running a procedure counts, because a procedure can write with its owner's permissions. */
    // Members of db_datareader own an empty schema of that name. Such schemas are numbered from 16384. Visitors own the empty schema guest.
    private static final String FIND_WRITE = """
            SELECT TOP (1) f.permission + ' on ' + f.place
            FROM (
                SELECT permission_name COLLATE DATABASE_DEFAULT AS permission, 'the database ' + DB_NAME() AS place
                FROM sys.fn_my_permissions(NULL, 'DATABASE')
                WHERE permission_name NOT IN ('SELECT', 'SHOWPLAN', 'UNMASK') AND permission_name NOT LIKE 'CONNECT%' AND permission_name NOT LIKE 'VIEW %'
                UNION ALL
                SELECT p.name, 'the schema ' + s.name
                FROM sys.schemas s CROSS JOIN (VALUES ('INSERT'), ('UPDATE'), ('DELETE'), ('EXECUTE'), ('ALTER')) p (name)
                WHERE s.schema_id < 16384 AND s.name <> 'guest' AND HAS_PERMS_BY_NAME(QUOTENAME(s.name), 'SCHEMA', p.name) = 1
                UNION ALL
                SELECT p.name, SCHEMA_NAME(o.schema_id) + '.' + o.name
                FROM sys.objects o CROSS JOIN (VALUES ('INSERT'), ('UPDATE'), ('DELETE'), ('EXECUTE'), ('ALTER')) p (name)
                WHERE o.is_ms_shipped = 0 AND o.type IN ('U', 'V', 'P', 'PC')
                  AND HAS_PERMS_BY_NAME(QUOTENAME(SCHEMA_NAME(o.schema_id)) + '.' + QUOTENAME(o.name), 'OBJECT', p.name) = 1
                UNION ALL
                SELECT DISTINCT c.permission_name COLLATE DATABASE_DEFAULT, 'a column of ' + SCHEMA_NAME(o.schema_id) + '.' + o.name
                FROM sys.database_permissions c JOIN sys.objects o ON o.object_id = c.major_id
                WHERE c.class = 1 AND c.minor_id > 0 AND c.permission_name = 'UPDATE'
                  AND HAS_PERMS_BY_NAME(QUOTENAME(SCHEMA_NAME(o.schema_id)) + '.' + QUOTENAME(o.name), 'OBJECT', 'UPDATE', COL_NAME(c.major_id, c.minor_id), 'COLUMN') = 1
                UNION ALL
                SELECT 'membership of ' + r.name, 'the database msdb'
                FROM sys.database_principals r
                WHERE DB_NAME() = 'msdb' AND r.type = 'R' AND r.name NOT IN ('public', 'db_datareader', 'db_denydatareader', 'db_denydatawriter') AND IS_ROLEMEMBER(r.name) = 1
                UNION ALL
                SELECT 'IMPERSONATE', 'the user ' + u.name
                FROM sys.database_principals u
                WHERE u.type IN ('S', 'U', 'E') AND u.principal_id <> DATABASE_PRINCIPAL_ID() AND HAS_PERMS_BY_NAME(QUOTENAME(u.name), 'USER', 'IMPERSONATE') = 1
            ) f""";
    /** A linked server counts, because what its login may do there is not known, and a change made there is not undone. Only those that the account can use are listed. */
    private static final String FIND_SERVER_WRITE = """
            SELECT TOP (1) f.permission + ' on ' + f.place
            FROM (
                SELECT permission_name COLLATE DATABASE_DEFAULT AS permission, 'the server' AS place
                FROM sys.fn_my_permissions(NULL, 'SERVER')
                WHERE permission_name NOT IN ('CONNECT SQL', 'CONNECT ANY DATABASE', 'SELECT ALL USER SECURABLES') AND permission_name NOT LIKE 'VIEW %'
                UNION ALL
                SELECT 'IMPERSONATE', 'the login ' + l.name COLLATE DATABASE_DEFAULT
                FROM sys.server_principals l
                WHERE l.type IN ('S', 'U', 'E') AND l.name <> SUSER_SNAME() AND HAS_PERMS_BY_NAME(QUOTENAME(l.name), 'LOGIN', 'IMPERSONATE') = 1
                UNION ALL
                SELECT 'a login', 'the linked server ' + s.name COLLATE DATABASE_DEFAULT
                FROM sys.servers s
                WHERE s.is_linked = 1 AND (s.is_data_access_enabled = 1 OR s.is_rpc_out_enabled = 1)
            ) f""";
    /** Azure SQL Database has no linked servers or server permissions, and a connection cannot change to another database. */
    private static final String ONE_DATABASE = "SELECT 1 WHERE SERVERPROPERTY('EngineEdition') = 5";
    private static final String OTHER_DATABASES = """
            SELECT name FROM sys.databases
            WHERE name NOT IN ('tempdb', DB_NAME()) AND HAS_DBACCESS(name) = 1""";
    private final Map<SourceConnection, Instant> passed = new ConcurrentHashMap<>();

    /** @throws StepException if the account is not limited to reading */
    void require(SourceConnection source, Connection connection) throws SQLException {
        Instant last = passed.get(source);
        if (last != null && last.plus(REPEAT_AFTER).isAfter(Instant.now())) {
            return;
        }
        refuseAny(FIND_WRITE, source, connection);
        if (texts(ONE_DATABASE, connection).isEmpty()) {
            refuseAny(FIND_SERVER_WRITE, source, connection);
            checkOtherDatabases(source, connection);
        }
        passed.put(source, Instant.now());
    }

    private static void checkOtherDatabases(SourceConnection source, Connection connection) throws SQLException {
        String own = connection.getCatalog();
        for (String database : texts(OTHER_DATABASES, connection)) {
            connection.setCatalog(database);
            refuseAny(FIND_WRITE, source, connection);
        }
        connection.setCatalog(own);
    }

    private static void refuseAny(String query, SourceConnection source, Connection connection) throws SQLException {
        List<String> found = texts(query, connection);
        if (!found.isEmpty()) {
            throw new StepException("The data source was not used, because its account can do more than read",
                    "Data source '%s' has %s. Ask for a read-only account.".formatted(source.name(), found.getFirst()), null);
        }
    }

    private static List<String> texts(String query, Connection connection) throws SQLException {
        List<String> texts = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                texts.add(rows.getString(1));
            }
        }
        return texts;
    }
}
