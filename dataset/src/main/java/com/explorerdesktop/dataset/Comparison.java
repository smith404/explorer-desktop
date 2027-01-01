// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import java.util.List;

/**
 * Asks how two results differ.
 *
 * @param keys columns that say which rows belong together. Rows with the same keys are added up
 * @param measures number columns to compare
 * @param unchanged true to include rows that are the same in both
 */
public record Comparison(List<String> keys, List<String> measures, boolean unchanged, int limit) {
}
