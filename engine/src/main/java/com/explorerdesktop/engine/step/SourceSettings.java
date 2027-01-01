// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import java.util.function.UnaryOperator;

/** How this function app signs in to data sources. */
public final class SourceSettings {

    private final UnaryOperator<String> environment;

    public SourceSettings(UnaryOperator<String> environment) {
        this.environment = environment;
    }

    /** @param reference name of the application setting that holds the secret */
    public String secret(String reference) {
        String value = reference == null || reference.isBlank() ? null : environment.apply(reference);
        if (value == null || value.isEmpty()) {
            throw new StepException("The data source is not completely set up", "The secret '" + reference + "' is not configured", null);
        }
        return value;
    }

    /**
     * The managed identity that reads data sources. It is not the one that keeps track of runs, so a query cannot reach
     * the application's own tables. Null uses the default identity.
     */
    public String clientId() {
        String id = environment.apply("SOURCE_CLIENT_ID");
        return id == null || id.isBlank() ? null : id;
    }

    public boolean trustServerCertificate() {
        return Boolean.parseBoolean(environment.apply("SOURCE_TRUST_SERVER_CERTIFICATE"));
    }
}
