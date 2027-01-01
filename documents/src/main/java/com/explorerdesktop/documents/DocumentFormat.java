// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.util.Arrays;

/** Kinds of document that can be made. */
public enum DocumentFormat {
    WORD("Word", ".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    EXCEL("Excel", ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PDF("PDF", ".pdf", "application/pdf");

    public final String label;
    public final String ending;
    public final String mediaType;

    DocumentFormat(String label, String ending, String mediaType) {
        this.label = label;
        this.ending = ending;
        this.mediaType = mediaType;
    }

    public static DocumentFormat ofFile(String name) {
        return Arrays.stream(values()).filter(f -> name.endsWith(f.ending)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Not a document: " + name));
    }
}
