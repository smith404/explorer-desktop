// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api;

import com.azure.storage.blob.BlobServiceClientBuilder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mssqlserver.MSSQLServerContainer;

/** A SQL Server and a storage emulator that the tests share. Each test class has a database of its own, because the server also does work by itself. */
final class TestServers {

    private static final MSSQLServerContainer SQL = new MSSQLServerContainer(LocalImages.of("mcr.microsoft.com/mssql/server")).acceptLicense();
    private static final GenericContainer<?> STORAGE = new GenericContainer<>(LocalImages.of("mcr.microsoft.com/azure-storage/azurite"))
            .withCommand("azurite", "--blobHost", "0.0.0.0", "--skipApiVersionCheck").withExposedPorts(10000);

    static {
        List.of(SQL, STORAGE).parallelStream().forEach(GenericContainer::start);
        new BlobServiceClientBuilder().connectionString(storage()).buildClient().createBlobContainerIfNotExists("results");
    }

    private TestServers() {
    }

    /** Makes a database, and points the application to it. */
    static void use(String database, DynamicPropertyRegistry registry) {
        try (Connection admin = DriverManager.getConnection(SQL.getJdbcUrl(), SQL.getUsername(), SQL.getPassword()); Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        registry.add("APP_DB_URL", () -> SQL.getJdbcUrl() + ";databaseName=" + database);
        registry.add("APP_DB_USER", SQL::getUsername);
        registry.add("APP_DB_PASSWORD", SQL::getPassword);
        registry.add("AppStorage", TestServers::storage);
    }

    /** The key is the emulator's published default. */
    static String storage() {
        return "DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey="
                + "Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw=="
                + ";BlobEndpoint=http://" + STORAGE.getHost() + ":" + STORAGE.getMappedPort(10000) + "/devstoreaccount1;";
    }
}
