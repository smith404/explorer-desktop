// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.core.http.HttpMethod;
import com.azure.core.http.policy.HttpPipelinePolicy;
import com.azure.core.util.BinaryData;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.common.policy.RequestRetryOptions;
import com.azure.storage.common.policy.RetryPolicyType;
import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.dataset.UnstorableValueException;
import com.explorerdesktop.documents.DocumentFormat;
import com.explorerdesktop.documents.DocumentStepExecutor;
import com.explorerdesktop.documents.StarterTemplate;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.step.DataSources;
import com.explorerdesktop.engine.step.ScriptStepExecutor;
import com.explorerdesktop.engine.step.SourceSettings;
import com.explorerdesktop.engine.step.SqlStepExecutor;
import com.explorerdesktop.engine.step.StepException;
import com.explorerdesktop.engine.step.StorageStepExecutor;
import com.explorerdesktop.engine.store.ListStore;
import com.explorerdesktop.engine.store.ResultStore;
import com.explorerdesktop.engine.store.RunStore;
import com.explorerdesktop.engine.store.SourceCatalogue;
import com.explorerdesktop.engine.store.TemplateStore;
import com.explorerdesktop.functions.Messages.DaxMessage;
import com.explorerdesktop.functions.Messages.DaxReply;
import com.explorerdesktop.functions.Messages.DaxRequest;
import com.explorerdesktop.functions.Messages.StepOutcome;
import com.explorerdesktop.functions.Messages.StepRef;
import com.explorerdesktop.script.ScriptServer;
import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** Runs every step type against a real SQL Server, storage emulator and script service. */
class StepServiceTest {

    private static final MSSQLServerContainer SQL =
            new MSSQLServerContainer(LocalImages.of("mcr.microsoft.com/mssql/server")).acceptLicense();
    private static final GenericContainer<?> STORAGE =
            new GenericContainer<>(LocalImages.of("mcr.microsoft.com/azure-storage/azurite"))
                    .withCommand("azurite", "--blobHost", "0.0.0.0", "--skipApiVersionCheck").withExposedPorts(10000);
    /** The emulator's published default key. */
    private static final String KEY =
            "Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==";

    @TempDir
    static Path scripts;
    @TempDir
    Path work;
    private static SQLServerDataSource database;
    private static RunStore runs;
    private static ResultStore results;
    private static BlobContainerClient storage;
    private static ScriptServer scriptServer;
    private static StepService service;
    private static String sources;
    private static final List<DaxMessage> DAX = new ArrayList<>();

    @BeforeAll
    static void start() throws Exception {
        List.of(SQL, STORAGE).parallelStream().forEach(GenericContainer::start);
        database = new SQLServerDataSource();
        database.setURL(SQL.getJdbcUrl());
        database.setUser(SQL.getUsername());
        database.setPassword(SQL.getPassword());
        for (String part : Files.readString(Path.of("../api/src/main/resources/db/migration/V1__schema.sql")).split("GO\n")) {
            sql(part);
        }
        sql("CREATE DATABASE elsewhere");
        for (String login : List.of("reader", "inserts", "runs", "elsewhere", "imitates", "columns", "mails", "lends", "linked")) {
            sql("CREATE LOGIN %1$s WITH PASSWORD = '%2$s'; CREATE USER %1$s FOR LOGIN %1$s; GRANT SELECT TO %1$s".formatted(login, SQL.getPassword()));
        }
        sql("CREATE TABLE kept (a INT); INSERT INTO kept VALUES (1)");
        sql("CREATE PROCEDURE change_kept AS DELETE FROM kept");
        sql("GRANT INSERT ON kept TO inserts; GRANT EXECUTE ON change_kept TO runs; GRANT IMPERSONATE ON USER::inserts TO imitates");
        sql("USE elsewhere; CREATE USER elsewhere FOR LOGIN elsewhere; ALTER ROLE db_datawriter ADD MEMBER elsewhere; CREATE USER reader FOR LOGIN reader; ALTER ROLE db_datareader ADD MEMBER reader");
        sql("GRANT UPDATE (a) ON kept TO columns; GRANT IMPERSONATE ON LOGIN::inserts TO lends");
        sql("USE msdb; CREATE USER mails FOR LOGIN mails; ALTER ROLE UtilityIMRWriter ADD MEMBER mails");
        sql("EXEC sp_addlinkedserver 'far', '', 'MSOLEDBSQL', 'localhost'; EXEC sp_droplinkedsrvlogin 'far', NULL; EXEC sp_addlinkedsrvlogin 'far', 'false', 'linked', 'reader', 'x'");
        String blob = "http://" + STORAGE.getHost() + ":" + STORAGE.getMappedPort(10000) + "/devstoreaccount1";
        sources = """
                [{"name":"db","environments":["SANDBOX"],"type":"SQLSERVER","description":"Test","server":"%1$s,%2$d","database":"master","username":"reader","secret":"SRC_SQL"},
                 {"name":"inserts","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"inserts","secret":"SRC_SQL"},
                 {"name":"runs","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"runs","secret":"SRC_SQL"},
                 {"name":"elsewhere","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"elsewhere","secret":"SRC_SQL"},
                 {"name":"imitates","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"imitates","secret":"SRC_SQL"},
                 {"name":"columns","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"columns","secret":"SRC_SQL"},
                 {"name":"mails","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"mails","secret":"SRC_SQL"},
                 {"name":"lends","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"lends","secret":"SRC_SQL"},
                 {"name":"linked","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"linked","secret":"SRC_SQL"},
                 {"name":"admin","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"sa","secret":"SRC_SQL"},
                 {"name":"nosecret","environments":["SANDBOX"],"type":"SQLSERVER","server":"%1$s,%2$d","database":"master","username":"sa","secret":"MISSING"},
                 {"name":"files","environments":["SANDBOX","LIVE"],"type":"STORAGE","server":"%3$s","database":"source","username":"devstoreaccount1","secret":"SRC_BLOB"},
                 {"name":"cube","environments":["SANDBOX"],"type":"ANALYSIS_SERVICES","server":"asazure://uksouth.asazure.windows.net/risk","database":"Risk","maxQueries":50},
                 {"name":"narrow","environments":["SANDBOX"],"type":"ANALYSIS_SERVICES","server":"s","database":"d","maxQueries":2},
                 {"name":"wide","environments":["SANDBOX"],"type":"ANALYSIS_SERVICES","server":"s","database":"d"}]"""
                .formatted(SQL.getHost(), SQL.getMappedPort(1433), blob);
        DataSources dataSources = new DataSources(() -> sources);
        new SourceCatalogue(withRightsFromAzure()).publish(dataSources.all());
        BlobContainerClient source = new BlobServiceClientBuilder().connectionString(
                "DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=" + KEY + ";BlobEndpoint=" + blob + ";")
                .buildClient().createBlobContainer("source");
        source.getServiceClient().createBlobContainer(TemplateStore.CONTAINER);
        source.getBlobClient("in/north.csv").upload(BinaryData.fromString("region,amount\nN,1.5\nN,2\n"));
        results = new ResultStore(source);
        storage = source;
        SQLServerDataSource limited = withRightsFromAzure();
        runs = new RunStore(limited);
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        scriptServer = new ScriptServer(port, scripts, 2, Duration.ofSeconds(20), "128m");
        scriptServer.start();
        SourceSettings settings = new SourceSettings(Map.of("SOURCE_TRUST_SERVER_CERTIFICATE", "true", "SRC_SQL", SQL.getPassword(), "SRC_BLOB", KEY)::get);
        service = new StepService(runs, results, Map.of(
                StepType.SQL, new SqlStepExecutor(settings, Duration.ofSeconds(30)), StepType.STORAGE, new StorageStepExecutor(settings),
                StepType.SCRIPT, new ScriptStepExecutor(URI.create("http://localhost:" + port), null, Duration.ofSeconds(30)),
                StepType.DOCUMENT, new DocumentStepExecutor(results.templates()::find)),
                dataSources, new ListStore(limited, results), DAX::add, new StepService.Rules(null, 3));
    }

    /** Connects with what infra/database-access.sql gives the functions, so a missing right shows here and not in Azure. */
    private static SQLServerDataSource withRightsFromAzure() throws Exception {
        if ("0".equals(value("SELECT COUNT(*) FROM sys.server_principals WHERE name = 'explorer-functions'"))) {
            sql("CREATE LOGIN [explorer-functions] WITH PASSWORD = '%s'; CREATE USER [explorer-functions] FOR LOGIN [explorer-functions]".formatted(SQL.getPassword()));
            sql(String.join("\n", Files.readAllLines(Path.of("../infra/database-access.sql")).stream().filter(l -> l.startsWith("GRANT") && l.contains("[explorer-functions]")).toList()));
        }
        SQLServerDataSource limited = new SQLServerDataSource();
        limited.setURL(SQL.getJdbcUrl());
        limited.setUser("explorer-functions");
        limited.setPassword(SQL.getPassword());
        return limited;
    }

    @AfterAll
    static void stop() {
        scriptServer.close();
        SQL.stop();
        STORAGE.stop();
    }

    private static void sql(String text) throws SQLException {
        try (Connection connection = database.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(text);
        }
    }

    private static String value(String text) throws SQLException {
        try (Connection connection = database.getConnection(); Statement statement = connection.createStatement();
                var rows = statement.executeQuery(text)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static String createRun(String inputs, String... steps) throws SQLException {
        String item = UUID.randomUUID().toString();
        String run = UUID.randomUUID().toString();
        String definition = """
                {"schemaVersion":1,"retention":{"days":30},"inputs":[{"name":"region","type":"TEXT","required":false},{"name":"day","type":"DATE","required":false},{"name":"count","type":"INTEGER"},{"name":"share","type":"DECIMAL"},{"name":"exact","type":"BOOLEAN"},
                 {"name":"codes","type":"TEXT","multiple":true},{"name":"notches","type":"TABLE","parent":"codes",
                  "columns":[{"name":"notch","type":"INTEGER","defaultValue":"0"}]}],
                 "steps":[%s]}""".formatted(String.join(",", steps)).replace("'", "''");
        sql("INSERT INTO item (id, kind, name, description) VALUES ('%s','TOOL','%s','')".formatted(item, item));
        sql("INSERT INTO item_version (item_id, version, stage, definition, author) VALUES ('%s',1,'SANDBOX','{}','t')".formatted(item));
        sql("INSERT INTO run (id, item_id, version, environment, definition, inputs, status, requested_by, owner_id) VALUES ('%s','%s',1,'SANDBOX','%s','%s','QUEUED','t','%s')"
                .formatted(run, item, definition, inputs.replace("'", "''"), run));
        for (int i = 0; i < steps.length; i++) {
            sql("INSERT INTO run_step (run_id, step_id, position, status) VALUES ('%s','s%d',%d,'PENDING')".formatted(run, i, i));
        }
        return run;
    }

    private static String step(int index, String type, String connection, String code, String extra) {
        return "{\"id\":\"s%d\",\"type\":\"%s\",\"connection\":\"%s\",\"code\":\"%s\"%s}".formatted(index, type, connection, code, extra);
    }

    private List<List<Object>> rows(String run, String step) {
        Manifest manifest = results.manifest(runs.resultPath(run, step));
        List<Path> files = results.download(runs.resultPath(run, step), manifest.parts().stream().map(Part::name).toList(),
                work.resolve(run + step));
        return new DatasetReader(work).page(files, manifest.columns(), new DatasetReader.Query(0, 100, null, false, null, List.of())).rows();
    }

    private static String error(String run, String step) throws SQLException {
        return value("SELECT CONCAT(error, ': ', error_detail) FROM run_step WHERE run_id = '" + run + "' AND step_id = '" + step + "'");
    }

    @Test
    void runsSqlStorageAndScriptTogether() throws Exception {
        String run = createRun("{\"region\":\"north\",\"day\":\"2026-01-31\"}",
                step(0, "SQL", "db", "SELECT {{ region }} AS region, {{ day }} AS d, CAST(1.25 AS money) m, CAST(1 AS bit) b, SYSDATETIMEOFFSET() o, NEWID() id, 1 AS x, 2 AS x", ""),
                step(1, "STORAGE", "files", "in/{{ region }}.csv", ",\"format\":\"CSV\""),
                step(2, "SCRIPT", "", "eachRow('s1') { emit(who: rows('s0')[0].region, twice: it.amount * 2) }", ",\"dependsOn\":[\"s0\",\"s1\"]"));
        var plan = service.begin(run);
        assertThat(plan.waves()).hasSize(2);
        for (String step : List.of("s0", "s1", "s2")) {
            assertThat(service.execute(new StepRef(run, step))).as(String.valueOf(error(run, step))).isEqualTo(StepOutcome.SUCCEEDED);
        }
        service.finish(run);
        assertThat(rows(run, "s0").getFirst().getFirst()).isEqualTo("north");
        assertThat(results.manifest(runs.resultPath(run, "s0")).columns()).extracting(Column::name).endsWith("x", "x_2");
        assertThat(results.manifest(runs.resultPath(run, "s0")).columns()).extracting(Column::type).containsExactly(ColumnType.STRING,
                ColumnType.DATE, ColumnType.DECIMAL, ColumnType.BOOLEAN, ColumnType.TIMESTAMP, ColumnType.STRING, ColumnType.LONG, ColumnType.LONG);
        assertThat(rows(run, "s2")).isEqualTo(List.of(List.of("north", 3.0), List.of("north", 4.0)));
        assertThat(value("SELECT status FROM run WHERE id = '" + run + "'")).isEqualTo("SUCCEEDED");
    }

    private static String limit(String name, String step, String by, String calculation, String column, String rule, int limit) {
        return "{\"name\":\"%s\",\"step\":\"%s\",\"by\":%s,\"calculation\":\"%s\",\"column\":\"%s\",\"rule\":\"%s\",\"limit\":%d}"
                .formatted(name, step, by == null ? "null" : '"' + by + '"', calculation, column, rule, limit);
    }

    private static String judged(String... limits) throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT * FROM (VALUES ('IT', 60), ('IT', 50), ('ES', 70)) t (country, loss)", ""),
                step(1, "SQL", "db", "SELECT 'x' country, 1 loss WHERE 1 = 0", ""));
        sql("UPDATE run SET definition = JSON_MODIFY(definition, '$.limits', JSON_QUERY('[%s]')) WHERE id = '%s'".formatted(String.join(",", limits), run));
        service.begin(run);
        assertThat(List.of(service.execute(new StepRef(run, "s0")), service.execute(new StepRef(run, "s1")))).containsOnly(StepOutcome.SUCCEEDED);
        service.finish(run);
        assertThat(value("SELECT status FROM run WHERE id = '" + run + "'")).isEqualTo("SUCCEEDED");
        return value("SELECT CONCAT(outcome, ' ', limit_results) FROM run WHERE id = '" + run + "'");
    }

    @Test
    void checksLimitsBeforeARunEnds() throws Exception {
        assertThat(judged()).isBlank();
        assertThat(judged(limit("All", "s0", null, "SUM", "loss", "AT_MOST", 180), limit("Rows", "s0", null, "COUNT", "country", "AT_LEAST", 3))).startsWith("PASSED ");
        assertThat(judged(limit("Each", "s0", "country", "SUM", "loss", "AT_MOST", 100), limit("All", "s0", null, "SUM", "loss", "AT_MOST", 180)))
                .startsWith("BREACHED ").contains("\"breaches\":1").containsSubsequence("IT", "110", "ES", "70");
        assertThat(judged(limit("Rows", "s1", null, "COUNT", "country", "AT_LEAST", 1))).startsWith("BREACHED ");
        assertThat(judged(limit("Empty", "s1", null, "SUM", "loss", "AT_MOST", 1))).startsWith("UNKNOWN ").contains("There is nothing to check");
        assertThat(judged(limit("Typo", "s0", null, "SUM", "lost", "AT_MOST", 1))).startsWith("UNKNOWN ").contains("lost");
    }

    @Test
    void refusesAccountsThatCanWrite() throws Exception {
        Map<String, String> found = Map.of("inserts", "INSERT on dbo.kept", "runs", "EXECUTE on dbo.change_kept", "elsewhere", "on the database elsewhere",
                "imitates", "IMPERSONATE on the user inserts", "admin", "on the database master", "columns", "UPDATE on a column of dbo.kept",
                "mails", "membership of UtilityIMR", "lends", "IMPERSONATE on the login inserts", "linked", "a login on the linked server far");
        for (var source : found.entrySet()) {
            String run = createRun("{}", step(0, "SQL", source.getKey(), "SELECT a FROM kept", ""));
            assertThat(service.execute(new StepRef(run, "s0"))).as(source.getKey()).isEqualTo(StepOutcome.FAILED);
            assertThat(error(run, "s0")).contains("can do more than read", source.getValue());
        }
        String run = createRun("{}", step(0, "SQL", "db", "SELECT a FROM kept", ""), step(1, "SQL", "db", "DELETE FROM kept OUTPUT deleted.a", ""),
                step(2, "SQL", "db", "EXEC change_kept", ""));
        assertThat(service.execute(new StepRef(run, "s0"))).as(String.valueOf(error(run, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(run, "s1"))).isEqualTo(StepOutcome.FAILED);
        assertThat(service.execute(new StepRef(run, "s2"))).isEqualTo(StepOutcome.FAILED);
        assertThat(value("SELECT COUNT(*) FROM kept")).isEqualTo("1");
    }

    @Test
    void inputsCannotChangeTheQuery() throws Exception {
        String run = createRun("{\"region\":\"x'; DROP TABLE run; --\"}", step(0, "SQL", "db", "SELECT {{ region }} r", ""));
        assertThat(service.execute(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(rows(run, "s0")).isEqualTo(List.of(List.of("x'; DROP TABLE run; --")));
    }

    @Test
    void reportsFailuresAndSkipsTheRest() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT * FROM missing_table", ""), step(1, "SQL", "nosecret", "SELECT 1 a", ""),
                step(2, "SQL", "nowhere", "SELECT 1 a", ""), step(3, "STORAGE", "files", "none.csv", ",\"format\":\"CSV\""),
                step(4, "SQL", "db", "SELECT 1 a", ""));
        service.begin(run);
        for (int i = 0; i < 4; i++) {
            assertThat(service.execute(new StepRef(run, "s" + i))).isEqualTo(StepOutcome.FAILED);
        }
        service.finish(run);
        assertThat(error(run, "s0")).startsWith("The query failed: ").contains("missing_table");
        assertThat(error(run, "s1")).contains("'MISSING' is not configured");
        assertThat(error(run, "s2")).contains("not set up for test");
        assertThat(error(run, "s3")).contains("not found");
        assertThat(value("SELECT status FROM run_step WHERE step_id = 's4' AND run_id = '" + run + "'")).isEqualTo("SKIPPED");
        assertThat(value("SELECT status FROM run WHERE id = '" + run + "'")).isEqualTo("FAILED");
    }

    private static String finished(String code) throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", code, ""));
        sql("UPDATE run SET reuse_since = DATEADD(HOUR, -1, SYSUTCDATETIME()) WHERE id = '" + run + "'");
        service.begin(run);
        assertThat(service.execute(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        service.finish(run);
        return run;
    }

    private static void expire(String run) throws SQLException {
        sql("UPDATE run SET keep_until = DATEADD(DAY, -1, SYSUTCDATETIME()) WHERE id = '" + run + "'");
    }

    @Test
    void deletesResultsOnlyWhenTheLastRunThatUsesThemIsOver() throws Exception {
        String code = "SELECT 'kept " + UUID.randomUUID() + "' a";
        String first = finished(code);
        String second = finished(code);
        String path = runs.resultPath(first, "s0");
        assertThat(runs.resultPath(second, "s0")).isEqualTo(path);
        assertThat(value("SELECT DATEDIFF(DAY, finished_at, keep_until) FROM run WHERE id = '" + first + "'")).isEqualTo("30");
        results.upload("runs/" + first + "/s0/stopped", "part", Files.writeString(work.resolve("part"), "x"));

        service.deleteExpired();
        assertThat(results.exists(path)).isTrue();
        expire(first);
        service.deleteExpired();
        assertThat(results.exists(path)).isTrue();
        assertThat(value("SELECT CONCAT(s.status, s.result_path, IIF(r.results_deleted_at IS NULL, ' kept', ' deleted')) FROM run r JOIN run_step s ON s.run_id = r.id WHERE r.id = '" + first + "'"))
                .isEqualTo("SUCCEEDED deleted");
        assertThat(rows(second, "s0")).hasSize(1);
        expire(second);
        service.deleteExpired();
        assertThat(results.exists(path)).isFalse();
    }

    @Test
    void sharedListsKeepTheirNewestValues() throws Exception {
        String old = finished("SELECT 'old " + UUID.randomUUID() + "' a");
        String newest = finished("SELECT 'new " + UUID.randomUUID() + "' a");
        sql("UPDATE item SET kind = 'LIST' WHERE id IN (SELECT item_id FROM run WHERE id IN ('%s', '%s'))".formatted(old, newest));
        sql("UPDATE run SET item_id = (SELECT item_id FROM run WHERE id = '%s') WHERE id = '%s'".formatted(newest, old));
        sql("UPDATE run SET requested_at = DATEADD(HOUR, -1, requested_at) WHERE id = '" + old + "'");
        expire(old);
        expire(newest);
        service.deleteExpired();
        assertThat(value("SELECT STRING_AGG(IIF(results_deleted_at IS NULL, 'kept', 'deleted'), ' ') WITHIN GROUP (ORDER BY requested_at) FROM run WHERE id IN ('%s', '%s')".formatted(old, newest)))
                .isEqualTo("deleted kept");
    }

    @Test
    void aMissingLockDoesNotStopARunButIsNotClaimed() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT 1 a", ""));
        sql("UPDATE run SET environment = 'LIVE', definition = JSON_MODIFY(definition, '$.retention', JSON_QUERY('{\"days\":3653,\"locked\":true}')) WHERE id = '" + run + "'");
        service.begin(run);
        service.finish(run);
        assertThat(value("SELECT CONCAT(results_locked, ' ', DATEDIFF(DAY, finished_at, keep_until)) FROM run WHERE id = '" + run + "'")).isEqualTo("0 3653");
    }

    @Test
    void cancelledRunsStopBeforeTheNextStep() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT 1 a", ""));
        sql("UPDATE run SET status = 'CANCELLING' WHERE id = '" + run + "'");
        assertThat(service.execute(new StepRef(run, "s0"))).isEqualTo(StepOutcome.FAILED);
        service.finish(run);
        assertThat(value("SELECT status FROM run WHERE id = '" + run + "'")).isEqualTo("CANCELLED");
    }

    @Test
    void cancellingStopsAQueryThatIsRunning() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "WAITFOR DELAY '00:01:00'; SELECT 1 a", ""), step(1, "SQL", "db", "SELECT 1 a", ""));
        service.begin(run);
        var query = CompletableFuture.supplyAsync(() -> service.execute(new StepRef(run, "s0")));
        await(() -> "RUNNING".equals(value("SELECT status FROM run_step WHERE step_id = 's0' AND run_id = '" + run + "'")));
        sql("UPDATE run SET status = 'CANCELLING' WHERE id = '" + run + "'");
        assertThat(query.get(20, TimeUnit.SECONDS)).isEqualTo(StepOutcome.FAILED);
        assertThat(error(run, "s0")).isEqualTo("Cancelled: ");
        assertThat(service.stop(run)).containsExactly("s1");
        assertThat(stored("runs/" + run + "/cancelled")).isEmpty();
    }

    private static void await(Callable<Boolean> happened) throws Exception {
        for (int i = 0; i < 100 && !happened.call(); i++) {
            Thread.sleep(100);
        }
    }

    private static DaxRequest request(DaxMessage message) {
        return JsonMapper.builder().build().readValue(stored(message.path() + "/request.json"), DaxRequest.class);
    }

    private static String stored(String name) {
        return storage.getBlobClient(name).downloadContent().toString();
    }

    private static String running(String owner, String source) throws SQLException {
        String run = createRun("{}", step(0, "DAX", source, "EVALUATE T", ""));
        sql("UPDATE run SET owner_id = '%s' WHERE id = '%s'".formatted(owner, run));
        service.begin(run);
        return run;
    }

    @Test
    void stepsWaitUntilTheirDataSourceAndTheirOwnerHaveAPlaceFree() throws Exception {
        List<String> started = new ArrayList<>();
        for (String person : List.of("ann", "ben")) {
            String run = running(person, "narrow");
            assertThat(service.submitDax(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SENT);
            started.add(run);
        }
        // Trying again does not take a second place.
        assertThat(service.submitDax(new StepRef(started.getFirst(), "s0"))).isEqualTo(StepOutcome.SENT);
        String third = running("cat", "narrow");
        assertThat(service.submitDax(new StepRef(third, "s0"))).isEqualTo(StepOutcome.WAITING);
        assertThat(value("SELECT CONCAT(status, ' ', source) FROM run_step WHERE run_id = '" + third + "'")).isEqualTo("PENDING narrow SANDBOX");
        service.daxFinished(new DaxReply(started.getFirst(), "s0", false, "x", null, "none"));
        assertThat(service.submitDax(new StepRef(third, "s0"))).isEqualTo(StepOutcome.SENT);

        for (int i = 0; i < 2; i++) {
            assertThat(service.submitDax(new StepRef(running("cat", "wide"), "s0"))).isEqualTo(StepOutcome.SENT);
        }
        assertThat(service.submitDax(new StepRef(running("cat", "wide"), "s0"))).isEqualTo(StepOutcome.WAITING);
        assertThat(service.submitDax(new StepRef(running("dan", "wide"), "s0"))).isEqualTo(StepOutcome.SENT);
        // A step that has ended is not run again.
        assertThat(service.submitDax(new StepRef(started.getFirst(), "s0"))).isEqualTo(StepOutcome.FAILED);
    }

    @Test
    void endsRunsThatNobodyWorksOn() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT 1 a", ""), step(1, "SQL", "db", "SELECT 1 a", ""));
        assertThat(service.unfinished(10)).doesNotContainKey(run);
        sql("UPDATE run SET requested_at = DATEADD(HOUR, -1, requested_at) WHERE id = '" + run + "'");
        assertThat(service.unfinished(10)).containsEntry(run, "QUEUED");
        service.begin(run);
        service.interrupted(run);
        assertThat(error(run, "s0")).startsWith("The run was interrupted");
        assertThat(value("SELECT STRING_AGG(status, ' ') WITHIN GROUP (ORDER BY position) FROM run_step WHERE run_id = '" + run + "'")).isEqualTo("FAILED SKIPPED");
        assertThat(value("SELECT status FROM run WHERE id = '" + run + "'")).isEqualTo("FAILED");
        assertThat(service.unfinished(10)).doesNotContainKey(run);

        String done = createRun("{}", step(0, "SQL", "db", "SELECT 1 a", ""));
        service.begin(done);
        service.execute(new StepRef(done, "s0"));
        service.interrupted(done);
        assertThat(value("SELECT status FROM run WHERE id = '" + done + "'")).isEqualTo("SUCCEEDED");
    }

    /** The .NET function reads and writes the same files in its own tests. */
    private static String contract(String name) throws IOException {
        return Files.readString(Path.of("../dax-function/contract", name + ".json"));
    }

    @Test
    void speaksTheSameLanguageAsTheDaxFunction() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        String run = createRun("{\"region\":\"Zürich \\\"Nord\\\"\",\"day\":\"2026-01-30\",\"count\":-9007199254740993,\"share\":0.125,\"exact\":true}", step(0, "DAX", "cube",
                "EVALUATE ROW(\\\"a\\\", {{ region }}, \\\"b\\\", {{ day }}, \\\"c\\\", {{ count }}, \\\"d\\\", {{ share }}, \\\"e\\\", {{ exact }}, \\\"f\\\", {{ nothing }})", ""));
        sql("UPDATE run SET definition = REPLACE(CAST(definition AS NVARCHAR(MAX)), '{\"name\":\"count\"', '{\"name\":\"nothing\",\"type\":\"TEXT\"},{\"name\":\"count\"') WHERE id = '" + run + "'");
        service.begin(run);
        assertThat(service.submitDax(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SENT);
        DaxMessage message = DAX.getLast();
        assertThat(json.readTree(stored(message.path() + "/request.json"))).isEqualTo(json.readTree(contract("request")));
        assertThat(json.readTree(json.writeValueAsString(message)).toString().replace(message.path(), "runs/run/s0/1").replace(run, "run"))
                .isEqualTo(json.readTree(contract("message")).toString());

        Manifest manifest = Manifest.fromJson(contract("manifest"));
        assertThat(manifest.columns()).extracting(Column::type).containsExactly(ColumnType.STRING, ColumnType.LONG, ColumnType.DOUBLE, ColumnType.DECIMAL, ColumnType.BOOLEAN, ColumnType.TIMESTAMP);
        assertThat(List.of(manifest.rows(), manifest.bytes())).containsExactly(2L, 70L);
        assertThat(json.readValue(contract("reply-succeeded"), DaxReply.class)).isEqualTo(new DaxReply("run", "s0", true, null, null, "runs/run/s0/1-1"));
        assertThat(json.readValue(contract("reply-failed"), DaxReply.class)).isEqualTo(new DaxReply("run", "s0", false, "The query failed", "Column 'x' was not found", "runs/run/s0/1-1"));
    }

    /** The service, with a storage account that fails the next time a file with this ending is written, and a script service that is away. */
    private static StepService faulty(AtomicReference<String> ending) {
        HttpPipelinePolicy fault = (context, next) -> {
            String wanted = ending.get();
            boolean hit = wanted != null && context.getHttpRequest().getHttpMethod() == HttpMethod.PUT && context.getHttpRequest().getUrl().getPath().endsWith(wanted);
            if (hit) {
                ending.set(null);
            }
            return hit ? Mono.error(new IOException("the storage account went away")) : next.process();
        };
        ResultStore store = new ResultStore(new BlobServiceClientBuilder().connectionString("DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=" + KEY
                + ";BlobEndpoint=" + storage.getServiceClient().getAccountUrl() + ";").retryOptions(new RequestRetryOptions(RetryPolicyType.FIXED, 1, 10, null, null, null))
                .addPolicy(fault).buildClient().getBlobContainerClient(storage.getBlobContainerName()));
        SourceSettings settings = new SourceSettings(Map.of("SOURCE_TRUST_SERVER_CERTIFICATE", "true", "SRC_SQL", SQL.getPassword())::get);
        return new StepService(runs, store, Map.of(StepType.SQL, new SqlStepExecutor(settings, Duration.ofSeconds(30)),
                StepType.SCRIPT, new ScriptStepExecutor(URI.create("http://localhost:1"), null, Duration.ofSeconds(5))),
                new DataSources(() -> sources), new ListStore(database, store), DAX::add, new StepService.Rules(null, 3));
    }

    @Test
    void aStepThatLosesItsStorageIsRepeatedWithoutMixingFiles() throws Exception {
        for (String ending : List.of("part-00000.parquet", "manifest.json")) {
            AtomicReference<String> broken = new AtomicReference<>(ending);
            StepService service = faulty(broken);
            String run = createRun("{}", step(0, "SQL", "db", "SELECT 1 a UNION ALL SELECT 2", ""), step(1, "SQL", "db", "SELECT COUNT(*) AS n FROM {{ s0 }} AS s", ",\"dependsOn\":[\"s0\"]"));
            service.begin(run);
            StepRef first = new StepRef(run, "s0");
            // An exception means that the functions try again. The step is still running until then, and has no result.
            assertThatThrownBy(() -> service.execute(first)).as(ending).isNotInstanceOf(StepException.class).hasStackTraceContaining("went away");
            assertThat(value("SELECT CONCAT(status, result_path) FROM run_step WHERE step_id = 's0' AND run_id = '" + run + "'")).isEqualTo("RUNNING");
            assertThat(service.execute(first)).isEqualTo(StepOutcome.SUCCEEDED);
            assertThat(service.execute(new StepRef(run, "s1"))).isEqualTo(StepOutcome.SUCCEEDED);
            service.finish(run);
            assertThat(rows(run, "s0")).hasSize(2);
            assertThat(rows(run, "s1")).containsExactly(List.of(2L));
            assertThat(value("SELECT status FROM run WHERE id = '" + run + "'")).isEqualTo("SUCCEEDED");
        }
    }

    @Test
    void aQueryThatFailsHalfwayLeavesEarlierResultsAlone() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT 7 a", ""),
                step(1, "SQL", "db", "SELECT 1 / (400000 - n) AS a FROM (SELECT TOP (500000) ROW_NUMBER() OVER (ORDER BY (SELECT 1)) AS n FROM sys.all_columns a CROSS JOIN sys.all_columns b) t", ""),
                step(2, "SCRIPT", "", "emit(a: 1)", ",\"dependsOn\":[\"s1\"]"));
        service.begin(run);
        assertThat(service.execute(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(run, "s1"))).isEqualTo(StepOutcome.FAILED);
        service.finish(run);
        assertThat(error(run, "s1")).contains("zero");
        assertThat(value("SELECT CONCAT(result_path, row_count) FROM run_step WHERE step_id = 's1' AND run_id = '" + run + "'")).isEmpty();
        assertThat(rows(run, "s0")).containsExactly(List.of(7L));
        assertThat(value("SELECT STRING_AGG(status, ' ') WITHIN GROUP (ORDER BY position) FROM run_step WHERE run_id = '" + run + "'")).isEqualTo("SUCCEEDED FAILED SKIPPED");
    }

    @Test
    void aScriptServiceThatIsAwayIsNotTheFaultOfTheScript() throws Exception {
        String run = createRun("{}", step(0, "SCRIPT", "", "emit(a: 1)", ""));
        service.begin(run);
        StepRef script = new StepRef(run, "s0");
        StepService away = faulty(new AtomicReference<>());
        assertThatThrownBy(() -> away.execute(script)).isInstanceOf(IllegalStateException.class).hasMessageContaining("Script service problem");
        assertThat(service.execute(script)).isEqualTo(StepOutcome.SUCCEEDED);
    }

    @Test
    void aValueThatCannotBeStoredIsNotTriedAgain() throws Exception {
        StepService service = new StepService(runs, results, Map.of(StepType.SQL, context -> {
            throw new UnstorableValueException("Column 'n' holds whole numbers but got 1.5", null);
        }), new DataSources(() -> sources), new ListStore(database, results), DAX::add, new StepService.Rules(null, 3));
        String run = createRun("{}", step(0, "SQL", "db", "SELECT 1 n", ""));
        service.begin(run);
        assertThat(service.execute(new StepRef(run, "s0"))).isEqualTo(StepOutcome.FAILED);
        assertThat(value("SELECT CONCAT(error, ': ', error_detail) FROM run_step WHERE run_id = '" + run + "'"))
                .isEqualTo("The step gave a value that cannot be stored: Column 'n' holds whole numbers but got 1.5");
    }

    @Test
    void twoWorkersOnOneStepGiveOneResult() throws Exception {
        String run = createRun("{}", step(0, "SQL", "db", "SELECT COUNT(*) AS n FROM sys.all_columns a CROSS JOIN (SELECT TOP (200) 1 x FROM sys.all_columns) b", ""));
        service.begin(run);
        StepRef step = new StepRef(run, "s0");
        // The queue may deliver the same work twice.
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            List<Future<StepOutcome>> both = List.of(workers.submit(() -> service.execute(step)), workers.submit(() -> service.execute(step)));
            for (Future<StepOutcome> worker : both) {
                assertThat(worker.get(60, TimeUnit.SECONDS)).isEqualTo(StepOutcome.SUCCEEDED);
            }
        }
        assertThat(rows(run, "s0")).hasSize(1);
    }

    @Test
    void sendsDaxAndRecordsTheReplyOnce() throws Exception {
        String run = createRun("{\"region\":\"N\"}", step(0, "DAX", "cube", "EVALUATE FILTER('T', 'T'[r] = {{ region }})", ""));
        service.begin(run);
        assertThat(service.submitDax(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SENT);
        DaxMessage message = DAX.getLast();
        DaxRequest request = request(message);
        assertThat(request.parameters()).containsExactly(new Messages.DaxParameter("t__1", "TEXT", "N"));
        assertThat(request.database()).isEqualTo("Risk");
        Manifest manifest = new Manifest(List.of(Column.of("r", ColumnType.STRING)), List.of(new Part("part-00000.parquet", 7, 70)));
        results.complete(message.path() + "-1", manifest);
        service.daxFinished(new DaxReply(run, "s0", true, null, null, message.path() + "-1"));
        service.daxFinished(new DaxReply(run, "s0", false, "late duplicate", null, message.path() + "-2"));
        assertThat(value("SELECT CONCAT(status, row_count) FROM run_step WHERE run_id = '" + run + "'")).isEqualTo("SUCCEEDED7");
    }

    @Test
    void usesListsAndTablesInEveryStepType() throws Exception {
        sql("""
                INSERT INTO item (id, kind, name, description) VALUES ('11111111-1111-1111-1111-111111111111','LIST','Scale','');
                INSERT INTO item_version (item_id, version, stage, definition, author) VALUES ('11111111-1111-1111-1111-111111111111',1,'LIVE',
                 '{"schemaVersion":1,"retention":{"days":30},"list":{"items":[{"value":"AAA"},{"value":"AA"},{"value":"A"}]}}','t')""");
        String run = createRun("{\"codes\":[\"AAA\",\"AA\"],\"notches\":[{\"key\":\"AAA\",\"notch\":-2}]}",
                step(0, "SQL", "db", "SELECT n.code, n.notch FROM {{ notches }} AS n(code, notch) WHERE n.code IN ({{ codes }}) ORDER BY n.notch", ""),
                step(1, "LIST", "", "Scale", ""),
                step(2, "SCRIPT", "", "def scale = rows('s1')*.value; inputs.notches.each { n -> emit(from: n.key, to: scale[scale.indexOf(n.key) - n.notch], all: inputs.codes.size()) }",
                        ",\"dependsOn\":[\"s1\"]"),
                step(3, "DAX", "cube", "EVALUATE FILTER('T', 'T'[r] IN {{{ codes }}})", ""), step(4, "LIST", "", "Missing", ""));
        for (int i = 0; i < 3; i++) {
            assertThat(service.execute(new StepRef(run, "s" + i))).as(String.valueOf(error(run, "s" + i))).isEqualTo(StepOutcome.SUCCEEDED);
        }
        assertThat(rows(run, "s0")).isEqualTo(List.of(List.of("AAA", -2L), List.of("AA", 0L)));
        assertThat(rows(run, "s2")).isEqualTo(List.of(List.of("AAA", "A", 2L), List.of("AA", "AA", 2L)));
        assertThat(service.submitDax(new StepRef(run, "s3"))).isEqualTo(StepOutcome.SENT);
        assertThat(request(DAX.getLast()).query()).contains("IN {@t__1__1, @t__1__2}");
        assertThat(request(DAX.getLast()).parameters()).contains(new Messages.DaxParameter("t__1__2", "TEXT", "AA"));
        assertThat(service.execute(new StepRef(run, "s4"))).isEqualTo(StepOutcome.FAILED);
        assertThat(error(run, "s4")).contains("no values yet");
    }

    @Test
    void feedsResultsFromQueryToScriptToQueries() throws Exception {
        String run = createRun("{\"region\":\"north\",\"codes\":[\"AAA\"]}",
                step(0, "SQL", "db", "SELECT v.code, v.amount FROM (VALUES ('A', 5), ('B', 50), ('C', 70)) v(code, amount) {% if region %}WHERE {{ region }} = 'north'{% endif %}", ""),
                step(1, "SCRIPT", "", "eachRow('s0') { if (it.amount > 10) { emit(code: it.code, doubled: it.amount * 2.5G, day: java.time.LocalDate.of(2026, 1, 31)) } }", ",\"dependsOn\":[\"s0\"]"),
                step(2, "SQL", "db", "SELECT k.code, k.doubled, k.day FROM {{ s1 }} AS k WHERE k.code IN ({{ s1.code }}) AND k.doubled > {{ s1.size }} ORDER BY k.code", ",\"dependsOn\":[\"s1\"]"),
                step(3, "DAX", "cube", "EVALUATE FILTER(T, T[c] IN {{{ s1.code }}})", ",\"dependsOn\":[\"s1\"]"));
        for (String step : List.of("s0", "s1", "s2")) {
            assertThat(service.execute(new StepRef(run, step))).as(String.valueOf(error(run, step))).isEqualTo(StepOutcome.SUCCEEDED);
        }
        assertThat(rows(run, "s2").stream().map(r -> r.getFirst() + " " + r.get(2))).containsExactly("B 2026-01-31", "C 2026-01-31");
        assertThat(service.submitDax(new StepRef(run, "s3"))).isEqualTo(StepOutcome.SENT);
        assertThat(request(DAX.getLast()).query()).isEqualTo("EVALUATE FILTER(T, T[c] IN {@t__1__1, @t__1__2})");
        assertThat(request(DAX.getLast()).parameters()).contains(new Messages.DaxParameter("t__1__2", "TEXT", "C"));
        String recorded = "SELECT query FROM run_step WHERE run_id = '" + run + "' AND step_id = ";
        assertThat(value(recorded + "'s0'")).endsWith("WHERE N'north' = 'north'");
        assertThat(value(recorded + "'s1'")).isNull();
        assertThat(value(recorded + "'s2'")).contains("OPENJSON(N'[[\"B\",125");
        assertThat(value(recorded + "'s3'")).isEqualTo("EVALUATE FILTER(T, T[c] IN {\"B\", \"C\"})");
    }

    @Test
    void publishesDataSourcesWithoutTheirAddresses() throws Exception {
        assertThat(value("SELECT STRING_AGG(CONCAT(name, ' ', environment, ' ', type), ', ') WITHIN GROUP (ORDER BY name, environment) FROM data_source"))
                .isEqualTo("admin SANDBOX SQLSERVER, columns SANDBOX SQLSERVER, cube SANDBOX ANALYSIS_SERVICES, db SANDBOX SQLSERVER, elsewhere SANDBOX SQLSERVER, files LIVE STORAGE, files SANDBOX STORAGE, imitates SANDBOX SQLSERVER, "
                        + "inserts SANDBOX SQLSERVER, lends SANDBOX SQLSERVER, linked SANDBOX SQLSERVER, mails SANDBOX SQLSERVER, narrow SANDBOX ANALYSIS_SERVICES, nosecret SANDBOX SQLSERVER, runs SANDBOX SQLSERVER, wide SANDBOX ANALYSIS_SERVICES");
        SourceCatalogue catalogue = new SourceCatalogue(database);
        List<DataSources.Entry> before = new DataSources(() -> """
                [{"name":"db","environments":["LIVE"],"type":"SQLSERVER","description":"Changed","server":"s","database":"d"}]""").all();
        catalogue.publish(before);
        assertThat(value("SELECT STRING_AGG(CONCAT(name, environment, description), ',') FROM data_source")).isEqualTo("dbLIVEChanged");
        catalogue.publish(List.of());
        assertThat(value("SELECT COUNT(*) FROM data_source")).isEqualTo("0");
    }

    private static String reusing(String inputs, String... steps) throws SQLException {
        String run = createRun(inputs, steps);
        sql("UPDATE run SET reuse_since = DATEADD(HOUR, -24, SYSUTCDATETIME()) WHERE id = '" + run + "'");
        service.begin(run);
        return run;
    }

    private static boolean reused(String run, String step) throws SQLException {
        return "1".equals(value("SELECT CASE WHEN data_at < started_at THEN 1 ELSE 0 END FROM run_step WHERE run_id = '" + run + "' AND step_id = '" + step + "'"));
    }

    @Test
    void repeatsOnlyWhatChangedWhenAsked() throws Exception {
        String query = step(0, "SQL", "db", "SELECT NEWID() AS id, {{ region }} AS r", "");
        String script = step(1, "SCRIPT", "", "emit(id: rows('s0')[0].id, day: inputs.day)", ",\"dependsOn\":[\"s0\"]");
        String first = createRun("{\"region\":\"north\",\"day\":\"2026-01-30\"}", query, script);
        service.begin(first);
        for (String step : List.of("s0", "s1")) {
            assertThat(service.execute(new StepRef(first, step))).as(String.valueOf(error(first, step))).isEqualTo(StepOutcome.SUCCEEDED);
        }

        // Another day changes only the script, which is the only step that reads it.
        String second = reusing("{\"region\":\"north\",\"day\":\"2026-01-31\"}", query, script);
        assertThat(service.execute(new StepRef(second, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(second, "s1"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(List.of(reused(second, "s0"), reused(second, "s1"))).containsExactly(true, false);
        assertThat(rows(second, "s0")).isEqualTo(rows(first, "s0"));
        assertThat(rows(second, "s1").getFirst().get(1)).hasToString("2026-01-31");

        String same = reusing("{\"region\":\"north\",\"day\":\"2026-01-31\"}", query, script);
        assertThat(service.execute(new StepRef(same, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(same, "s1"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(List.of(reused(same, "s0"), reused(same, "s1"))).containsExactly(true, true);
        assertThat(value("SELECT CONCAT(row_count, status) FROM run_step WHERE step_id = 's1' AND run_id = '" + same + "'")).isEqualTo("1SUCCEEDED");

        String other = reusing("{\"region\":\"south\"}", query);
        assertThat(service.execute(new StepRef(other, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(reused(other, "s0")).isFalse();
        String notAsked = createRun("{\"region\":\"north\"}", query);
        assertThat(service.execute(new StepRef(notAsked, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(rows(notAsked, "s0")).isNotEqualTo(rows(first, "s0"));

        // Someone else's private run would show when it ran, so it is not reused. Its owner can.
        String secret = reusing("{\"region\":\"west\"}", query);
        sql("UPDATE run SET private_run = 1 WHERE id = '" + secret + "'");
        assertThat(service.execute(new StepRef(secret, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        String colleague = reusing("{\"region\":\"west\"}", query);
        sql("UPDATE run SET owner_id = 'someone else' WHERE id = '" + colleague + "'");
        assertThat(service.execute(new StepRef(colleague, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(rows(colleague, "s0")).isNotEqualTo(rows(secret, "s0"));
        sql("UPDATE run_step SET reuse_key = NULL WHERE run_id = '" + colleague + "'");
        String owner = reusing("{\"region\":\"west\"}", query);
        sql("UPDATE run SET owner_id = (SELECT owner_id FROM run WHERE id = '%s') WHERE id = '%s'".formatted(secret, owner));
        assertThat(service.execute(new StepRef(owner, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(rows(owner, "s0")).isEqualTo(rows(secret, "s0"));

        // Reusing a result again and again must not make its data look newer.
        sql("UPDATE run_step SET data_at = DATEADD(HOUR, -25, data_at) WHERE reuse_key IS NOT NULL");
        String late = reusing("{\"region\":\"north\"}", query);
        assertThat(service.execute(new StepRef(late, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(reused(late, "s0")).isFalse();
    }

    @Test
    void makesADocumentFromATemplateAndResults() throws Exception {
        byte[] file = StarterTemplate.make(DocumentFormat.WORD, "Exposure", List.of(), Map.of("s0", List.of(Column.of("name", ColumnType.STRING), Column.of("amount", ColumnType.DECIMAL))));
        String template = results.templates().add(file);
        String query = step(0, "SQL", "db", "SELECT 'North <1>' AS name, CAST(1234.5 AS DECIMAL(9,2)) AS amount", "");
        String extra = ",\"dependsOn\":[\"s0\"],\"template\":{\"id\":\"%s\",\"name\":\"a.docx\"}";
        String run = createRun("{\"region\":\"a/b\",\"day\":\"2026-01-31\"}", query, step(1, "DOCUMENT", "", "Exposure: {{ region }} {{ day }}", extra.formatted(template)));
        for (String step : List.of("s0", "s1")) {
            assertThat(service.execute(new StepRef(run, step))).as(String.valueOf(error(run, step))).isEqualTo(StepOutcome.SUCCEEDED);
        }
        Manifest made = results.manifest(runs.resultPath(run, "s1"));
        assertThat(made.columns()).isEmpty();
        assertThat(made.parts()).singleElement().satisfies(part -> assertThat(part.name()).isEqualTo("Exposure a b 31 Jan 2026.docx"));
        Path document = results.download(runs.resultPath(run, "s1"), List.of(made.parts().getFirst().name()), work).getFirst();
        try (var zip = new ZipFile(document.toFile())) {
            assertThat(new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(), StandardCharsets.UTF_8)).contains("North &lt;1&gt;", "1,234.50").doesNotContain("{");
        }

        String again = reusing("{\"region\":\"a/b\",\"day\":\"2026-01-31\"}", query, step(1, "DOCUMENT", "", "Another name", extra.formatted(template)));
        assertThat(service.execute(new StepRef(again, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(again, "s1"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(List.of(reused(again, "s0"), reused(again, "s1"))).containsExactly(true, false);

        String missing = createRun("{}", query, step(1, "DOCUMENT", "", "x", extra.formatted("0".repeat(64))));
        assertThat(service.execute(new StepRef(missing, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(missing, "s1"))).isEqualTo(StepOutcome.FAILED);
        assertThat(error(missing, "s1")).contains("is not stored here");
        String wrong = createRun("{}", step(0, "SQL", "db", "SELECT 1 AS other", ""), step(1, "DOCUMENT", "", "x", extra.formatted(template)));
        assertThat(service.execute(new StepRef(wrong, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(wrong, "s1"))).isEqualTo(StepOutcome.FAILED);
        assertThat(error(wrong, "s1")).contains("There is no column 'name'");
    }

    @Test
    void makesAPdfAndMakesItAgainOnlyWhenTheLayoutChanges() throws Exception {
        String query = step(0, "SQL", "db", "SELECT 'North' AS name, CAST(1234.5 AS DECIMAL(9,2)) AS amount", "");
        String extra = ",\"dependsOn\":[\"s0\"],\"layout\":{\"blocks\":[{\"type\":\"HEADING\",\"text\":\"%s\"},{\"type\":\"TABLE\",\"step\":\"s0\"}]}";
        String first = createRun("{}", query, step(1, "DOCUMENT", "", "Report", extra.formatted("A")));
        String same = reusing("{}", query, step(1, "DOCUMENT", "", "Report", extra.formatted("A")));
        String changed = reusing("{}", query, step(1, "DOCUMENT", "", "Report", extra.formatted("B")));
        for (String run : List.of(first, same, changed)) {
            assertThat(service.execute(new StepRef(run, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
            assertThat(service.execute(new StepRef(run, "s1"))).as(String.valueOf(error(run, "s1"))).isEqualTo(StepOutcome.SUCCEEDED);
        }
        assertThat(List.of(reused(same, "s1"), reused(changed, "s1"))).containsExactly(true, false);
        Path document = results.download(runs.resultPath(first, "s1"), List.of("Report.pdf"), work).getFirst();
        assertThat(Files.readAllBytes(document)).startsWith("%PDF-".getBytes(StandardCharsets.US_ASCII));

        String wrong = createRun("{}", step(0, "SQL", "db", "SELECT 'x' AS amount", ""),
                step(1, "DOCUMENT", "", "x", ",\"dependsOn\":[\"s0\"],\"layout\":{\"blocks\":[{\"type\":\"CHART\",\"step\":\"s0\",\"chart\":{\"x\":\"amount\",\"y\":[\"amount\"]}}]}"));
        assertThat(service.execute(new StepRef(wrong, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(service.execute(new StepRef(wrong, "s1"))).isEqualTo(StepOutcome.FAILED);
        assertThat(error(wrong, "s1")).contains("Part 1 (chart): column 'amount' has no numbers to draw");
    }

    @Test
    void doesNotSendDaxThatHasAnAnswer() throws Exception {
        String query = step(0, "DAX", "cube", "EVALUATE FILTER('U', 'U'[r] = @region)", "");
        String first = createRun("{\"region\":\"N\"}", query);
        service.begin(first);
        assertThat(service.submitDax(new StepRef(first, "s0"))).isEqualTo(StepOutcome.SENT);
        String path = DAX.getLast().path();
        Manifest manifest = new Manifest(List.of(Column.of("r", ColumnType.STRING)), List.of(new Part("part-00000.parquet", 7, 70)));
        results.complete(path, manifest);
        service.daxFinished(new DaxReply(first, "s0", true, null, null, path));
        results.delete(path + "/", List.of());
        int sent = DAX.size();

        // The files of this result are gone, so it is asked for again.
        assertThat(service.submitDax(new StepRef(reusing("{\"region\":\"N\"}", query), "s0"))).isEqualTo(StepOutcome.SENT);
        results.complete(path, manifest);
        String second = reusing("{\"region\":\"N\"}", query);
        assertThat(service.submitDax(new StepRef(second, "s0"))).isEqualTo(StepOutcome.SUCCEEDED);
        assertThat(DAX).hasSize(sent + 1);
        assertThat(runs.resultPath(second, "s0")).isEqualTo(path);
    }
}
