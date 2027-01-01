// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnNames;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.PartWriter;
import com.explorerdesktop.engine.query.QueryParameters;
import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import com.microsoft.sqlserver.jdbc.SQLServerException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Streams a SQL Server query into a stored result. */
public final class SqlStepExecutor implements StepExecutor {

    /** Deadlock, timeout, throttling and failover errors, which can succeed when retried. */
    private static final Set<Integer> TRANSIENT = Set.of(1205, -2, 4060, 10053, 10054, 10060, 10928, 10929, 40197,
            40501, 40613, 49918, 49919, 49920);
    private final SourceSettings settings;
    private final Duration timeout;
    private final ReadOnlyCheck readOnly = new ReadOnlyCheck();

    public SqlStepExecutor(SourceSettings settings, Duration timeout) {
        this.settings = settings;
        this.timeout = timeout;
    }

    @Override
    public Manifest execute(StepContext context) {
        var query = parameters(context);
        try (Connection connection = open(context.connection())) {
            readOnly.require(context.connection(), connection);
            // Never committed, so the server undoes anything a query managed to change when the connection closes.
            connection.setAutoCommit(false);
            return run(connection, query, context);
        } catch (SQLServerException e) {
            if (TRANSIENT.contains(e.getErrorCode()) || (e.getSQLState() != null && e.getSQLState().startsWith("08"))) {
                throw new IllegalStateException("Temporary database problem: " + e.getMessage(), e);
            }
            throw failed(e);
        } catch (SQLException e) {
            throw failed(e);
        }
    }

    private static StepException failed(SQLException e) {
        return new StepException("The query failed", e.getMessage(), e);
    }

    private Manifest run(Connection connection, QueryParameters.PositionalSql query, StepContext context) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            statement.setQueryTimeout(Math.toIntExact(timeout.toSeconds()));
            for (int i = 0; i < query.values().size(); i++) {
                statement.setObject(i + 1, query.values().get(i));
            }
            try (QueryStopper stopper = new QueryStopper(statement, context.cancelled())) {
                return read(statement, context, stopper);
            }
        }
    }

    private static Manifest read(PreparedStatement statement, StepContext context, QueryStopper stopper) throws SQLException {
        try {
            if (!statement.execute()) {
                throw new StepException("The query did not return any columns");
            }
            try (ResultSet rows = statement.getResultSet()) {
                return write(rows, context);
            }
        } catch (SQLException e) {
            if (stopper.stopped()) {
                throw new StepException(StepException.CANCELLED, null, e);
            }
            throw e;
        }
    }

    private static QueryParameters.PositionalSql parameters(StepContext context) {
        try {
            return QueryParameters.sql(context.step().code(), context.inputs());
        } catch (IllegalArgumentException e) {
            throw new StepException(e.getMessage(), e);
        }
    }

    private Connection open(SourceConnection source) throws SQLException {
        SQLServerDataSource dataSource = new SQLServerDataSource();
        String[] address = source.server().split(",", 2);
        dataSource.setServerName(address[0]);
        if (address.length == 2) {
            dataSource.setPortNumber(Integer.parseInt(address[1].trim()));
        }
        dataSource.setDatabaseName(source.database());
        dataSource.setEncrypt("true");
        dataSource.setTrustServerCertificate(settings.trustServerCertificate());
        dataSource.setApplicationIntent("ReadOnly");
        dataSource.setApplicationName("ExplorerDesktop");
        if (source.usesManagedIdentity()) {
            dataSource.setAuthentication("ActiveDirectoryManagedIdentity");
            if (settings.clientId() != null) {
                // With this kind of sign-in, the user is the identity's client id.
                dataSource.setUser(settings.clientId());
            }
        } else {
            dataSource.setUser(source.username());
            dataSource.setPassword(settings.secret(source.secretRef()));
        }
        return dataSource.getConnection();
    }

    private static Manifest write(ResultSet rows, StepContext context) throws SQLException {
        List<Column> columns = columns(rows.getMetaData());
        try (PartWriter writer = new PartWriter(context.workDirectory(), columns, PartWriter.DEFAULT_ROWS_PER_PART,
                context.sink())) {
            Object[] row = new Object[columns.size()];
            while (rows.next()) {
                for (int i = 0; i < row.length; i++) {
                    row[i] = value(rows, i + 1, columns.get(i).type());
                }
                writer.write(row);
            }
            return writer.finish();
        }
    }

    private static List<Column> columns(ResultSetMetaData meta) throws SQLException {
        List<String> labels = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            labels.add(meta.getColumnLabel(i));
        }
        List<String> names = ColumnNames.unique(labels);
        List<Column> columns = new ArrayList<>();
        for (int i = 1; i <= names.size(); i++) {
            columns.add(new Column(names.get(i - 1), type(meta.getColumnType(i)), meta.getScale(i)));
        }
        return columns;
    }

    private static ColumnType type(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> ColumnType.LONG;
            case Types.REAL, Types.FLOAT, Types.DOUBLE -> ColumnType.DOUBLE;
            case Types.DECIMAL, Types.NUMERIC, microsoft.sql.Types.MONEY, microsoft.sql.Types.SMALLMONEY ->
                ColumnType.DECIMAL;
            case Types.BIT, Types.BOOLEAN -> ColumnType.BOOLEAN;
            case Types.DATE -> ColumnType.DATE;
            case Types.TIMESTAMP, microsoft.sql.Types.DATETIMEOFFSET, microsoft.sql.Types.DATETIME,
                    microsoft.sql.Types.SMALLDATETIME -> ColumnType.TIMESTAMP;
            default -> ColumnType.STRING;
        };
    }

    private static Object value(ResultSet rows, int index, ColumnType type) throws SQLException {
        if (type == ColumnType.STRING) {
            return rows.getString(index);
        }
        Object value = rows.getObject(index);
        return switch (value) {
            case Date date -> date.toLocalDate();
            case Timestamp timestamp -> timestamp.toLocalDateTime();
            case microsoft.sql.DateTimeOffset offset ->
                offset.getOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            case null, default -> value;
        };
    }
}
