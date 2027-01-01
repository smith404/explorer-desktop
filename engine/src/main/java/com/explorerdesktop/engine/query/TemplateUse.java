// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import java.util.List;

/**
 * Something a template reads from outside itself.
 *
 * @param parts what it takes from it, such as a column
 * @param asName true if the value becomes the name of a column or table
 */
public record TemplateUse(String name, List<String> parts, boolean asName, int line) {
}
