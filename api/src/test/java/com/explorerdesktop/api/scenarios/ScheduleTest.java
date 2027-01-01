// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.scenarios;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.ListSpec.Item;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Checks when scenarios run by themselves, and with which choices. */
class ScheduleTest {

    private static final Instant FRIDAY = Instant.parse("2026-03-27T07:00:00Z");

    private static Schedule schedule(String time, String zone, String until, DayOfWeek... days) {
        return new Schedule(Set.of(days), LocalTime.parse(time), zone, LocalDate.parse(until), null);
    }

    @Test
    void keepsToLocalTimeWhenTheClocksChange() {
        Schedule plan = schedule("06:30", "Europe/Zurich", "2026-12-31", DayOfWeek.FRIDAY, DayOfWeek.MONDAY);
        assertThat(plan.next(Instant.parse("2026-03-27T05:00:00Z"))).isEqualTo("2026-03-27T05:30:00Z");
        assertThat(plan.next(FRIDAY)).isEqualTo("2026-03-30T04:30:00Z");
        assertThat(schedule("06:30", "UTC", "2026-12-31", DayOfWeek.FRIDAY).next(FRIDAY)).isEqualTo("2026-04-03T06:30:00Z");
    }

    @Test
    void endsOnItsLastDay() {
        assertThat(schedule("06:00", "UTC", "2026-03-30", DayOfWeek.MONDAY).next(FRIDAY)).isEqualTo("2026-03-30T06:00:00Z");
        assertThat(schedule("06:00", "UTC", "2026-03-29", DayOfWeek.MONDAY).next(FRIDAY)).isNull();
    }

    @Test
    void refusesWhatWouldNeverRunOrNeverEnd() {
        Schedule never = schedule("06:00", "UTC", "2026-03-29", DayOfWeek.MONDAY);
        Schedule endless = schedule("06:00", "UTC", "2028-01-01", DayOfWeek.MONDAY);
        Schedule nowhere = schedule("06:00", "Europe/Atlantis", "2026-06-01", DayOfWeek.MONDAY);
        assertThatThrownBy(() -> never.check(FRIDAY)).hasMessageContaining("before the first run");
        assertThatThrownBy(() -> endless.check(FRIDAY)).hasMessageContaining("within a year");
        assertThatThrownBy(() -> nowhere.check(FRIDAY)).hasMessageContaining("Unknown time zone");
        assertThatCode(() -> schedule("06:00", "UTC", "2026-06-01", DayOfWeek.MONDAY).check(FRIDAY)).doesNotThrowAnyException();
    }

    @Test
    void startsWithTheSameChoicesAsThePage() {
        List<InputSpec> inputs = ToolDefinition.fromJson("""
                {"schemaVersion":1,"retention":{"days":30},"inputs":[{"name":"city","type":"TEXT","list":"Cities","parent":"country","initial":"FIRST"},{"name":"country","type":"TEXT","multiple":true,"list":"Countries","initial":"ALL"},
                 {"name":"day","type":"DATE","list":"Days","initial":"LATEST"},{"name":"shift","type":"INTEGER","defaultValue":"0"},{"name":"fixed","type":"TEXT","list":"Cities","initial":"FIRST","defaultValue":"Bonn"}]}""").inputs();
        Map<String, List<Item>> lists = Map.of("Cities", List.of(new Item("Rome", "Rome", "IT"), new Item("Madrid", "Madrid", "ES")),
                "Countries", List.of(new Item("ES", "Spain", null), new Item("IT", "Italy", null)), "Days", List.of(new Item("2026-01-30", "", null), new Item("2026-02-27", "", null), new Item("2025-12-31", "", null)));
        assertThat(StartingValues.fill(inputs, Map.of(), lists::get))
                .isEqualTo(Map.of("city", "Rome", "country", List.of("ES", "IT"), "day", "2026-02-27"));
        assertThat(StartingValues.fill(inputs, Map.of("country", List.of("ES"), "gone", "x"), lists::get))
                .isEqualTo(Map.of("city", "Madrid", "country", List.of("ES"), "day", "2026-02-27"));
    }
}
