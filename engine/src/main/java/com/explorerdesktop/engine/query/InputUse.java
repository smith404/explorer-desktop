// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

/**
 * A place where a step uses something that people choose, or the result of an earlier step.
 *
 * @param line where it is in the step's text. 0 if it is somewhere else, such as in the layout of a document
 * @param guarded true if the step copes with nothing being chosen, for example inside <code>{% if name %}</code>
 * @param compared true if it comes straight after a comparison such as {@code =}, which takes a single value
 */
public record InputUse(String step, String name, int line, boolean guarded, boolean compared) {
}
