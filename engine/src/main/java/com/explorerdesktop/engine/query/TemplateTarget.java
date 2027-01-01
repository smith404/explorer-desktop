// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

/** Receives a template as it is filled in. */
public interface TemplateTarget {

    /** Text of the template. */
    void text(String text);

    /** The value of <code>{{ something }}</code>. */
    void value(Object value);

    /**
     * Asked about a loop that has nothing to repeat.
     *
     * @param start the text that the loop starts with
     * @return true to go through it once with empty values
     */
    default boolean fillsOnce(String start) {
        return false;
    }

    /** A turn of a loop starts. */
    default void enter(int turn) {
        // Most targets only need the text.
    }

    /** A turn of a loop ends. */
    default void leave() {
        // Most targets only need the text.
    }
}
