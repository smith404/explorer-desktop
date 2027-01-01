// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Keeps the tables of the database up to date. In Azure the server has no right to change them: a separate job does that with an identity of
 * its own, and the server only checks that it has.
 */
@Configuration
public class Schema {

    /** Starting the application with this argument brings the database up to date, and ends. */
    public static final String COMMAND = "schema";

    /** Changes the tables with the connection that the environment describes. */
    public static void migrate(String url, String user, String password) {
        Flyway.configure().dataSource(url, user, password).load().migrate();
    }

    /** A server that is newer than its database must not start. Azure then keeps the last one running. */
    @Bean
    FlywayMigrationStrategy strategy(AppProperties app) {
        return app.migrateDatabase() ? Flyway::migrate : Flyway::validate;
    }
}
