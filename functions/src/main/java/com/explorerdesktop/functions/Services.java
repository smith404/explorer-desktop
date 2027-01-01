// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import com.azure.core.util.BinaryData;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.storage.blob.models.BlobImmutabilityPolicyMode;
import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import com.azure.storage.queue.QueueMessageEncoding;
import com.explorerdesktop.documents.DocumentStepExecutor;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.step.DataSources;
import com.explorerdesktop.engine.step.ScriptStepExecutor;
import com.explorerdesktop.engine.step.SourceSettings;
import com.explorerdesktop.engine.step.SqlStepExecutor;
import com.explorerdesktop.engine.step.StorageStepExecutor;
import com.explorerdesktop.engine.store.ListStore;
import com.explorerdesktop.engine.store.ResultStore;
import com.explorerdesktop.engine.store.RunStore;
import com.explorerdesktop.engine.store.SourceCatalogue;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Builds the services once per worker process from application settings. */
final class Services {

    private static final Duration QUERY_TIMEOUT = Duration.ofHours(3);
    private static final int USUAL_QUERIES_PER_PERSON = 5;
    private static final Duration SCRIPT_TIMEOUT = Duration.ofMinutes(30);

    private static final DataSources SOURCES = new DataSources(() -> System.getenv("DATA_SOURCES"));

    private Services() {
    }

    private static HikariDataSource database;
    private static StepService steps;

    /** Lets the application server know which data sources are configured here. */
    static void publishSources() {
        new SourceCatalogue(database()).publish(SOURCES.all());
    }

    /** If something is not ready yet, this fails now and is tried again the next time. */
    static synchronized StepService steps() {
        if (steps == null) {
            steps = create();
        }
        return steps;
    }

    private static synchronized HikariDataSource database() {
        if (database == null) {
            database = dataSource();
        }
        return database;
    }

    private static StepService create() {
        SourceSettings settings = new SourceSettings(System::getenv);
        ResultStore results = ResultStore.connect(System.getenv("AppStorage"), System.getenv("AppStorage__blobServiceUri"), "results");
        QueueClient queue = queue("dax-requests");
        boolean sessions = Boolean.parseBoolean(System.getenv("SCRIPT_RUNNER_SESSIONS"));
        ScriptStepExecutor scripts = new ScriptStepExecutor(URI.create(require("SCRIPT_RUNNER_URL")),
                sessions ? new DefaultAzureCredentialBuilder().build() : null, SCRIPT_TIMEOUT);
        HikariDataSource source = database();
        return new StepService(new RunStore(source), results,
                Map.of(StepType.SQL, new SqlStepExecutor(settings, QUERY_TIMEOUT),
                        StepType.STORAGE, new StorageStepExecutor(settings), StepType.SCRIPT, scripts,
                        StepType.DOCUMENT, new DocumentStepExecutor(results.templates()::find)),
                SOURCES, new ListStore(source, results), message -> queue.sendMessage(BinaryData.fromString(JsonMapper.builder().build().writeValueAsString(message))),
                new StepService.Rules(lock(), queriesPerPerson()));
    }

    private static int queriesPerPerson() {
        String value = System.getenv("QUERIES_PER_PERSON");
        return value == null || value.isBlank() ? USUAL_QUERIES_PER_PERSON : Integer.parseInt(value);
    }

    private static BlobImmutabilityPolicyMode lock() {
        String mode = System.getenv("RESULT_LOCK");
        return mode == null || mode.isBlank() ? null : BlobImmutabilityPolicyMode.fromString(mode);
    }

    private static HikariDataSource dataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(require("APP_DB_URL"));
        config.setUsername(System.getenv("APP_DB_USER"));
        config.setPassword(System.getenv("APP_DB_PASSWORD"));
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(0);
        // A worker that starts while the database is away connects later.
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }

    private static QueueClient queue(String name) {
        QueueClientBuilder builder = new QueueClientBuilder().queueName(name).messageEncoding(QueueMessageEncoding.BASE64);
        String connection = System.getenv("AppStorage");
        if (connection == null || connection.isBlank()) {
            builder.endpoint(System.getenv("AppStorage__queueServiceUri")).credential(new DefaultAzureCredentialBuilder().build());
        } else {
            builder.connectionString(connection);
        }
        return builder.buildClient();
    }

    private static String require(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Application setting " + name + " is missing");
        }
        return value;
    }
}
