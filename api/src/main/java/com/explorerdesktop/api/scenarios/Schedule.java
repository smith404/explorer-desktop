// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.scenarios;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Set;

/**
 * When a scenario runs by itself.
 *
 * @param zone time zone of the person who chose the time, such as Europe/Zurich
 * @param until last day, so that nothing goes on for ever after people have forgotten it
 * @param privateRuns true if only the owner sees these runs
 */
public record Schedule(@NotEmpty Set<DayOfWeek> days, @NotNull LocalTime time, @NotNull String zone, @NotNull LocalDate until, Boolean privateRuns) {

    private static final int DAYS_AHEAD = 7;

    /** The first time after a moment, or null if there is none. */
    Instant next(Instant after) {
        ZoneId place = place();
        LocalDate first = after.atZone(place).toLocalDate();
        for (int i = 0; i <= DAYS_AHEAD; i++) {
            ZonedDateTime moment = first.plusDays(i).atTime(time).atZone(place);
            if (days.contains(moment.getDayOfWeek()) && moment.toInstant().isAfter(after) && !moment.toLocalDate().isAfter(until)) {
                return moment.toInstant();
            }
        }
        return null;
    }

    /** @throws IllegalArgumentException if it would never run, or for too long */
    void check(Instant now) {
        if (until.isAfter(now.atZone(place()).toLocalDate().plusYears(1))) {
            throw new IllegalArgumentException("Choose a last day within a year. You can extend it later");
        }
        if (next(now) == null) {
            throw new IllegalArgumentException("The last day is before the first run");
        }
    }

    private ZoneId place() {
        try {
            return ZoneId.of(zone);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Unknown time zone: " + zone, e);
        }
    }
}
