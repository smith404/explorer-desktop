// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import com.explorerdesktop.dataset.Summary.Function;
import java.math.BigDecimal;

/**
 * Something that every run of a tool is checked against, such as the most exposure to one country or the fewest rows.
 *
 * @param by column whose values are each judged by themselves, or null for the whole result
 * @param warning value from which a result is close to the limit, or null for no warning
 */
public record LimitSpec(String name, String step, String by, Function calculation, String column, Rule rule, BigDecimal limit, BigDecimal warning) {

    /** On which side of the limit a value has to stay. */
    public enum Rule {
        AT_MOST, AT_LEAST;

        boolean allows(BigDecimal value, BigDecimal limit) {
            return this == AT_MOST ? value.compareTo(limit) <= 0 : value.compareTo(limit) >= 0;
        }
    }

    public boolean hasGroups() {
        return by != null && !by.isBlank();
    }

    /** True if the value stays within the limit. */
    public boolean allows(BigDecimal value) {
        return rule.allows(value, limit);
    }

    /** True if the value is within the limit, but has reached the point where it is close. */
    public boolean isClose(BigDecimal value) {
        return warning != null && allows(value) && (value.compareTo(warning) == 0 || !rule.allows(value, warning));
    }
}
