// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

/**
 * Where a step reads from. Known only to the functions. Holds a reference to a secret, never the secret.
 *
 * @param server server name, or the account address for storage
 * @param database database, model or storage container
 * @param username login name; blank means the managed identity is used
 * @param secretRef name of the application setting that holds the password
 * @param place what its queries are counted under, which is the same for every environment that shares the entry
 * @param maxQueries how many steps may read from it at the same time
 */
public record SourceConnection(String name, Type type, String server, String database, String username,
        String secretRef, String place, int maxQueries) {

    /** Kind of source. */
    public enum Type { SQLSERVER, ANALYSIS_SERVICES, STORAGE }

    public boolean usesManagedIdentity() {
        return username == null || username.isBlank();
    }
}
