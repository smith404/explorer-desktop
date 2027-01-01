// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * One step of a tool.
 *
 * @param connection source connection name (SQL, DAX and storage steps)
 * @param code query text, storage path, Groovy script, shared list name or file name of a document, depending on the type
 * @param format file format of a storage step
 * @param dependsOn steps that must finish first; a script or document reads their results
 * @param template the Word or Excel file a document is made from. Left out of the stored text for other steps, which keeps that as it was before documents existed
 * @param layout what a PDF looks like, for a document without a template
 */
public record StepSpec(String id, String name, StepType type, String connection, String code, FileFormat format,
        List<String> dependsOn, @JsonInclude(JsonInclude.Include.NON_NULL) DocumentTemplate template,
        @JsonInclude(JsonInclude.Include.NON_NULL) PdfLayout layout) {

    /** Format of a file read from storage. */
    public enum FileFormat { CSV, PARQUET, JSON }

    /**
     * A Word or Excel file with tags in it.
     *
     * @param id where the file is stored, which depends only on what is in it
     * @param name what the file was called when it was added
     */
    public record DocumentTemplate(String id, String name) {
    }

    public StepSpec(String id, String name, StepType type, String connection, String code, FileFormat format, List<String> dependsOn) {
        this(id, name, type, connection, code, format, dependsOn, null, null);
    }

    @JsonCreator
    public StepSpec {
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        code = code == null ? "" : code;
    }
}
