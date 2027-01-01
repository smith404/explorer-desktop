// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.store;

import com.azure.core.util.BinaryData;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.models.BlobErrorCode;
import com.azure.storage.blob.models.BlobStorageException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/** Keeps the templates of documents. A template never changes: another version of the file is another template. */
public final class TemplateStore {

    public static final String CONTAINER = "templates";
    private static final Pattern ID = Pattern.compile("[0-9a-f]{64}");
    private final BlobContainerClient blobs;

    TemplateStore(BlobContainerClient blobs) {
        this.blobs = blobs;
    }

    /** The name of a template depends only on its data, so a stored one can be checked and shared. */
    public static String idOf(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public String add(byte[] data) {
        String id = idOf(data);
        if (!Boolean.TRUE.equals(blobs.getBlobClient(id).exists())) {
            blobs.getBlobClient(id).upload(BinaryData.fromBytes(data), true);
        }
        return id;
    }

    public Optional<byte[]> find(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(blobs.getBlobClient(id).downloadContent().toBytes());
        } catch (BlobStorageException e) {
            if (BlobErrorCode.BLOB_NOT_FOUND.equals(e.getErrorCode()) || BlobErrorCode.CONTAINER_NOT_FOUND.equals(e.getErrorCode())) {
                return Optional.empty();
            }
            throw e;
        }
    }
}
