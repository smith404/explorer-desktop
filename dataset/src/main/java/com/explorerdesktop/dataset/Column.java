// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** A result column. {@code scale} only applies to decimals. */
public record Column(String name, ColumnType type, int scale) {

    private static final int MAX_SCALE = 18;

    public Column {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A column needs a name");
        }
        scale = Math.clamp(scale, 0, MAX_SCALE);
    }

    public static Column of(String name, ColumnType type) {
        return new Column(name, type, 0);
    }

    @JsonIgnore
    String sqlType() {
        return switch (type) {
            case STRING -> "VARCHAR";
            case LONG -> "BIGINT";
            case DOUBLE -> "DOUBLE";
            case DECIMAL -> "DECIMAL(38," + scale + ")";
            case BOOLEAN -> "BOOLEAN";
            case DATE -> "DATE";
            case TIMESTAMP -> "TIMESTAMP";
        };
    }

    @JsonIgnore
    String quotedName() {
        return quote(name);
    }

    static String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }
}
