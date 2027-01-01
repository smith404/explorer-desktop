// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

/**
 * The name of a column or table, chosen while the query is being written. Names cannot be parameters, so they are
 * quoted in a way that nothing in them can end.
 */
record QueryName(String name, boolean table) {

    private static final int MAX_LENGTH = 128;

    QueryName {
        if (name == null || name.isBlank() || name.length() > MAX_LENGTH || name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("'" + name + "' cannot be the name of a column or table");
        }
    }

    static String column(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    /** SQL quotes tables and columns alike. DAX puts tables in single quotes. */
    String quoted(boolean dax) {
        return dax && table ? "'" + name.replace("'", "''") + "'" : column(name);
    }
}
