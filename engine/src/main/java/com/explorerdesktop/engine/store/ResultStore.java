// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.store;

import com.azure.core.util.BinaryData;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.blob.models.BlobImmutabilityPolicy;
import com.azure.storage.blob.models.BlobImmutabilityPolicyMode;
import com.azure.storage.blob.models.BlobItem;
import com.azure.storage.blob.models.BlobListDetails;
import com.azure.storage.blob.models.ListBlobsOptions;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.engine.query.QueryTable;
import com.explorerdesktop.engine.step.StepException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Stores results in the application's own storage container. */
public final class ResultStore {

    private final BlobContainerClient container;

    public ResultStore(BlobContainerClient container) {
        this.container = container;
    }

    /** @param connectionString used locally; when blank, {@code endpoint} and the managed identity are used */
    public static ResultStore connect(String connectionString, String endpoint, String containerName) {
        BlobServiceClientBuilder builder = new BlobServiceClientBuilder();
        if (connectionString == null || connectionString.isBlank()) {
            builder.endpoint(endpoint).credential(new DefaultAzureCredentialBuilder().build());
        } else {
            builder.connectionString(connectionString);
        }
        return new ResultStore(builder.buildClient().getBlobContainerClient(containerName));
    }

    /** The templates that documents are made from, in the same storage account. */
    public TemplateStore templates() {
        return new TemplateStore(container.getServiceClient().getBlobContainerClient(TemplateStore.CONTAINER));
    }

    public void upload(String prefix, String name, Path file) {
        container.getBlobClient(prefix + "/" + name).uploadFromFile(file.toString(), true);
    }

    /** Writing the manifest is what makes a result complete. */
    public void complete(String prefix, Manifest manifest) {
        container.getBlobClient(prefix + "/" + Manifest.FILE_NAME)
                .upload(BinaryData.fromString(manifest.toJson()), true);
    }

    /** Keeps a small text beside the results, such as a request that is too large for a queue. */
    public void write(String name, String text) {
        container.getBlobClient(name).upload(BinaryData.fromString(text), true);
    }

    /** False if a result was never finished or has been deleted. */
    public boolean exists(String prefix) {
        return container.getBlobClient(prefix + "/" + Manifest.FILE_NAME).exists();
    }

    public Manifest manifest(String prefix) {
        return Manifest.fromJson(container.getBlobClient(prefix + "/" + Manifest.FILE_NAME).downloadContent().toString());
    }

    /** Reads a whole result into memory, for use in a later step's query. */
    public QueryTable table(String prefix, String step, Path directory) {
        Manifest manifest = manifest(prefix);
        requireSmall(step, manifest);
        return table(manifest, download(prefix, manifest.parts().stream().map(Part::name).toList(), directory), directory);
    }

    /** @throws StepException if a result has too many rows for a query or document */
    public static void requireSmall(String step, Manifest manifest) {
        if (manifest.rows() > QueryTable.MAX_ROWS) {
            throw new StepException("Step '%s' has %,d rows, and a later query or document can use at most %,d. Group or filter them in a script first."
                    .formatted(step, manifest.rows(), QueryTable.MAX_ROWS));
        }
    }

    /** Reads files that are already here. */
    public static QueryTable table(Manifest manifest, List<Path> files, Path directory) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!files.isEmpty()) {
            new DatasetReader(directory).forEachRow(files, rows::add);
        }
        return QueryTable.of(manifest.columns(), rows);
    }

    /**
     * Stops everyone from changing or deleting the files of a run. With the mode LOCKED, the time can never be made shorter.
     *
     * @param folder ends with a slash
     */
    public void lock(String folder, Instant until, BlobImmutabilityPolicyMode mode) {
        OffsetDateTime end = until.truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC);
        for (BlobItem item : container.listBlobs(new ListBlobsOptions().setPrefix(folder), null)) {
            BlobClient file = container.getBlobClient(item.getName());
            BlobImmutabilityPolicy now = file.getProperties().getImmutabilityPolicy();
            // Azure allows few changes to a lock, so trying again leaves those alone that are done.
            if (now == null || now.getExpiryTime() == null || now.getExpiryTime().isBefore(end)) {
                file.setImmutabilityPolicy(new BlobImmutabilityPolicy().setExpiryTime(end).setPolicyMode(mode));
            }
        }
    }

    /**
     * Deletes the files in a folder, with the older versions that the storage account keeps of them.
     *
     * @param folder ends with a slash
     * @param except results in it that are still needed
     */
    public void delete(String folder, List<String> except) {
        ListBlobsOptions all = new ListBlobsOptions().setPrefix(folder).setDetails(new BlobListDetails().setRetrieveVersions(true));
        for (BlobItem item : container.listBlobs(all, null)) {
            if (except.stream().noneMatch(path -> item.getName().startsWith(path + "/"))) {
                BlobClient file = container.getBlobClient(item.getName());
                file.deleteIfExists();
                if (item.getVersionId() != null) {
                    file.getVersionClient(item.getVersionId()).deleteIfExists();
                }
            }
        }
    }

    /** Downloads the named files, reusing any already in the directory. */
    public List<Path> download(String prefix, List<String> names, Path directory) {
        List<Path> files = new ArrayList<>();
        try {
            Files.createDirectories(directory);
            for (String name : names) {
                Path file = directory.resolve(name);
                if (!Files.exists(file)) {
                    Path partial = Files.createTempFile(directory, "download", ".tmp");
                    container.getBlobClient(prefix + "/" + name).downloadToFile(partial.toString(), true);
                    Files.move(partial, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                files.add(file);
            }
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not download a stored result", e);
        }
    }
}
