// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

/** One file of a stored result. */
public record Part(String name, long rows, long bytes) {

    /** A name can come from a script, and must not lead out of the folder of its result. */
    public Part {
        if (name == null || name.isBlank() || name.startsWith(".") || name.contains("/") || name.contains("\\")) {
            throw new IllegalArgumentException("A result has a file with an unusable name");
        }
    }
}
