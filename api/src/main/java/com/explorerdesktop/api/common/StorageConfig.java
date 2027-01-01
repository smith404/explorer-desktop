// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.storage.queue.QueueMessageEncoding;
import com.azure.storage.queue.QueueServiceClient;
import com.azure.storage.queue.QueueServiceClientBuilder;
import com.explorerdesktop.engine.store.ListStore;
import com.explorerdesktop.engine.store.ResultStore;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;

/** Connects to the application storage account. */
@Configuration
public class StorageConfig {

    @Bean
    ResultStore resultStore(AppProperties app) {
        return ResultStore.connect(app.storage().connectionString(), app.storage().blobEndpoint(), "results");
    }

    @Bean
    ListStore listStore(DataSource database, ResultStore results) {
        // On a connection of its own it would wait for ever for what the caller's transaction has locked.
        return new ListStore(new TransactionAwareDataSourceProxy(database), results);
    }

    @Bean
    QueueServiceClient queues(AppProperties app) {
        QueueServiceClientBuilder builder = new QueueServiceClientBuilder().messageEncoding(QueueMessageEncoding.BASE64);
        if (app.storage().connectionString().isBlank()) {
            builder.endpoint(app.storage().queueEndpoint()).credential(new DefaultAzureCredentialBuilder().build());
        } else {
            builder.connectionString(app.storage().connectionString());
        }
        return builder.buildClient();
    }
}
