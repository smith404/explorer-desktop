// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

/**
 * How long the results of a tool are kept.
 *
 * @param days counted from the end of a run
 * @param locked true if nobody may change or delete results of runs in production before then, not even an administrator
 */
public record RetentionSpec(Integer days, boolean locked) {

    /** What a new tool starts with: a year, which can be a leap year. */
    public static final RetentionSpec USUAL = new RetentionSpec(366, false);
    /** A hundred years. */
    static final int MAX_DAYS = 36_525;
    /** Results of tests and of shared lists are only useful for a short time. */
    static final int TEST_DAYS = 90;
    static final int LIST_DAYS = 30;
}
