// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import com.azure.core.util.BinaryData;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.queue.QueueServiceClient;
import com.azure.storage.queue.QueueServiceClientBuilder;
import com.explorerdesktop.engine.store.TemplateStore;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Creates queues, containers and a sample file in the local storage emulator. In Azure, Bicep creates them. */
@Component
@Profile("local")
@ConditionalOnProperty("app.local-setup")
class LocalStorageSetup implements ApplicationRunner {

    private final String connection;

    LocalStorageSetup(AppProperties app) {
        this.connection = app.storage().connectionString();
    }

    @Override
    public void run(ApplicationArguments args) {
        QueueServiceClient queues = new QueueServiceClientBuilder().connectionString(connection).buildClient();
        List.of("run-requests", "run-requests-poison", "run-cancellations", "run-cancellations-poison", "dax-requests", "dax-requests-poison",
                        "dax-replies", "dax-replies-poison")
                .forEach(name -> queues.getQueueClient(name).createIfNotExists());
        var blobs = new BlobServiceClientBuilder().connectionString(connection).buildClient();
        blobs.createBlobContainerIfNotExists("results");
        blobs.createBlobContainerIfNotExists(TemplateStore.CONTAINER);
        BlobContainerClient samples = blobs.createBlobContainerIfNotExists("samples");
        samples.getBlobClient("limits/2026.csv").upload(
                BinaryData.fromString("region,limit\nNorth,1500\nSouth,900\nEast,2000\n"), true);
    }
}
