// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code app}.
 *
 * @param migrateDatabase true if the server itself keeps the tables up to date
 */
@ConfigurationProperties("app")
public record AppProperties(Entra entra, Storage storage, Results results, Release release, boolean migrateDatabase) {

    /** Identifiers the web page needs to sign in. They are not secret. */
    public record Entra(String tenantId, String clientId) {
    }

    /** Application storage account. The connection string is only used locally. */
    public record Storage(String connectionString, String blobEndpoint, String queueEndpoint) {
    }

    /** @param secondPerson true if whoever changed a version cannot be the one to put it in production */
    public record Release(boolean secondPerson) {
    }

    /**
     * How much of the server results may use. The sizes of the container in infra/compute.bicep go with these.
     *
     * @param maxSortBytes largest stored result that can be sorted or searched
     * @param maxDiskBytes most disk that downloaded results use together
     * @param pagesAtOnce how many pages and charts are made at the same time
     * @param filesAtOnce how many files are made for people at the same time
     * @param waitSeconds how long others wait for their turn
     */
    public record Results(long maxSortBytes, long maxDiskBytes, int pagesAtOnce, int filesAtOnce, int waitSeconds) {
    }
}
