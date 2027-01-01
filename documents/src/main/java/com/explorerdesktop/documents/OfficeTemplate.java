// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.engine.query.TemplateUse;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/** A Word or Excel file with tags such as <code>{{ total }}</code> in it. */
public interface OfficeTemplate {

    /**
     * Something the template takes from an input or a step.
     *
     * @param place where it is, in words
     */
    record Field(TemplateUse use, String place) {
    }

    /** @throws IllegalArgumentException if the file is not safe or a tag is wrong, with an explanation for whoever made the template */
    static OfficeTemplate read(byte[] data) {
        OfficeFile file = OfficeFile.read(data);
        return file.format() == DocumentFormat.WORD ? new WordTemplate(file) : new ExcelTemplate(file, data);
    }

    DocumentFormat format();

    /** Everything it reads, in the order of the document. */
    List<Field> fields();

    /**
     * Makes a document.
     *
     * @throws IllegalArgumentException if the values do not suit the template
     */
    void fill(Map<String, Object> values, OutputStream out) throws IOException;
}
