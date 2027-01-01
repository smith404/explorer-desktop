// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

/** What a step does. */
public enum StepType {
    SQL, DAX, STORAGE, SCRIPT, LIST, DOCUMENT;

    /** The others read what the application already holds. */
    public boolean needsConnection() {
        return this == SQL || this == DAX || this == STORAGE;
    }

    /** False for a step whose result is a file for people, which other steps and widgets cannot read. */
    public boolean givesRows() {
        return this != DOCUMENT;
    }
}
