// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api;

import com.explorerdesktop.api.common.Schema;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Starts the API, which also serves the web pages. */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class Application {

    public static void main(String[] args) {
        if (args.length == 1 && Schema.COMMAND.equals(args[0])) {
            Schema.migrate(System.getenv("APP_DB_URL"), System.getenv("APP_DB_USER"), System.getenv("APP_DB_PASSWORD"));
        } else {
            SpringApplication.run(Application.class, args);
        }
    }
}
