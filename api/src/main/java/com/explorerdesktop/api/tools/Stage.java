// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.tools;

/** The path of a tool version: changed in development, checked in test, used in production, then replaced. It can be cancelled before production. */
public enum Stage {
    DRAFT("in development"), SANDBOX("in test"), LIVE("in production"), RETIRED("replaced"), CANCELLED("cancelled");

    /** What people say of a version there. */
    public final String state;

    Stage(String state) {
        this.state = state;
    }

    /** What people call the data of an environment. */
    static String dataLabel(String environment) {
        return "LIVE".equals(environment) ? "production" : "test";
    }

    /** Only live versions use live connections. */
    public String environment() {
        return this == LIVE ? "LIVE" : "SANDBOX";
    }
}
