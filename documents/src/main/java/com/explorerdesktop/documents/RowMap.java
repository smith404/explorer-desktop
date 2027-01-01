// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.util.HashMap;
import java.util.Map;

/**
 * Says where the rows of a template went. A row can be repeated, left out or only moved. Inside a loop, a row is known by its turn, so
 * that a formula refers to its own turn and a total outside refers to all of them.
 */
final class RowMap {

    /** The turns of the loops that a row outside any loop is in. */
    static final String OUTSIDE = "";
    /** @param first first new row. @param last last new row */
    private record Range(int first, int last) {
    }

    private final Map<String, Range> places = new HashMap<>();
    private final int templateRows;
    private int rows;

    /** @param templateRows how many rows the template has. What comes after them moves down with the last one */
    RowMap(int templateRows) {
        this.templateRows = templateRows;
    }

    /** Adds the next row, made from a row of the template. Returns its number. */
    int add(int templateRow, String turns) {
        int row = rows++;
        for (String part = turns;; part = part.substring(0, Math.max(0, part.lastIndexOf('.')))) {
            places.merge(templateRow + ":" + part, new Range(row, row), (old, added) -> new Range(old.first(), row));
            if (part.isEmpty()) {
                return row;
            }
        }
    }

    /** The first row made from a row, or from the next one that was not left out. -1 if there is none. */
    int start(int templateRow, String turns) {
        for (int row = templateRow; row < templateRows; row++) {
            Range place = place(row, turns);
            if (place != null) {
                return place.first();
            }
        }
        return templateRow < templateRows ? rows : templateRow - templateRows + rows;
    }

    /** The last row made from a row, or from the one before it that was not left out. -1 if there is none. */
    int end(int templateRow, String turns) {
        if (templateRow >= templateRows) {
            return templateRow - templateRows + rows;
        }
        for (int row = templateRow; row >= 0; row--) {
            Range place = place(row, turns);
            if (place != null) {
                return place.last();
            }
        }
        return -1;
    }

    /** True if a row was not left out. */
    boolean has(int templateRow) {
        return templateRow >= templateRows || places.containsKey(templateRow + ":");
    }

    private Range place(int row, String turns) {
        for (String part = turns;; part = part.substring(0, Math.max(0, part.lastIndexOf('.')))) {
            Range found = places.get(row + ":" + part);
            if (found != null || part.isEmpty()) {
                return found;
            }
        }
    }
}
