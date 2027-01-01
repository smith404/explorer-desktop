// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.azure.core.exception.HttpResponseException;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.common.StorageSharedKeyCredential;
import com.explorerdesktop.dataset.DatasetException;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.PartWriter;
import com.explorerdesktop.engine.query.QueryParameters;
import java.nio.file.Path;
import java.util.List;

/** Reads a CSV, Parquet or JSON file from a registered storage container. */
public final class StorageStepExecutor implements StepExecutor {

    private final SourceSettings settings;

    public StorageStepExecutor(SourceSettings settings) {
        this.settings = settings;
    }

    @Override
    public Manifest execute(StepContext context) {
        try {
            String path = QueryParameters.path(context.step().code(), context.inputs());
            Path local = context.workDirectory().resolve("source-file");
            container(context.connection()).getBlobClient(path).downloadToFile(local.toString(), true);
            return new DatasetReader(context.workDirectory()).convert(List.of(local),
                    DatasetReader.Format.valueOf(context.step().format().name()), PartWriter.DEFAULT_ROWS_PER_PART,
                    context.sink());
        } catch (HttpResponseException e) {
            int status = e.getResponse() == null ? 0 : e.getResponse().getStatusCode();
            if (status == 404) {
                throw new StepException("The file was not found", e);
            }
            if (status == 401 || status == 403) {
                throw new StepException("Access to the storage container was refused", e);
            }
            throw e;
        } catch (IllegalArgumentException e) {
            throw new StepException(e.getMessage(), e);
        } catch (DatasetException e) {
            throw new StepException("The file could not be read", e.getMessage(), e);
        }
    }

    private BlobContainerClient container(SourceConnection source) {
        BlobServiceClientBuilder builder = new BlobServiceClientBuilder().endpoint(source.server());
        if (source.usesManagedIdentity()) {
            builder.credential(new DefaultAzureCredentialBuilder().managedIdentityClientId(settings.clientId()).build());
        } else {
            builder.credential(new StorageSharedKeyCredential(source.username(), settings.secret(source.secretRef())));
        }
        return builder.buildClient().getBlobContainerClient(source.database());
    }
}
