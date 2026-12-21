package com.parkview.ruleengine.domain.value;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.MonthDay;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The validity dates and the season in the frozen copy of a rule (ADR 0047): additive, and what was stored before still reads. */
class AppliedRuleValidityTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static ZoneRule rule(LocalDate from, LocalDate to, MonthDay seasonFrom, MonthDay seasonTo) {
        return new ZoneRule(UUID.fromString("11111111-1111-1111-1111-111111111111"), "z1", "Night ban", 10, List.of(), null, Set.of(1, 2, 3),
                LocalTime.of(22, 0), LocalTime.of(6, 0), true, null, true, null, null, null, null, from, to, seasonFrom, seasonTo);
    }

    @Test
    void theDatesAndTheSeasonAreCopiedAsText() {
        AppliedRule applied = AppliedRule.of(rule(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 3, 31), MonthDay.of(11, 1), MonthDay.of(3, 31)),
                AppliedRule.NO_PARKING);

        assertThat(applied.validFrom()).isEqualTo("2026-12-28");
        assertThat(applied.validTo()).isEqualTo("2027-03-31");
        assertThat(applied.seasonFrom()).isEqualTo("11-01");
        assertThat(applied.seasonTo()).isEqualTo("03-31");
    }

    @Test
    void aSeasonDayIsWrittenWithTwoDigits() {
        AppliedRule applied = AppliedRule.of(rule(null, null, MonthDay.of(6, 5), MonthDay.of(8, 9)), AppliedRule.NO_PARKING);

        assertThat(applied.seasonFrom()).isEqualTo("06-05");
        assertThat(applied.seasonTo()).isEqualTo("08-09");
    }

    @Test
    void aRuleWithoutDatesHasNullsSoItsFrozenFormIsTheOldOne() {
        AppliedRule applied = AppliedRule.of(rule(null, null, null, null), AppliedRule.NO_PARKING);

        assertThat(applied.validFrom()).isNull();
        assertThat(applied.validTo()).isNull();
        assertThat(applied.seasonFrom()).isNull();
        assertThat(applied.seasonTo()).isNull();
    }

    @Test
    void theNewFieldsRoundTripThroughJson() {
        AppliedRule applied = AppliedRule.of(rule(LocalDate.of(2026, 12, 28), null, MonthDay.of(11, 1), MonthDay.of(3, 31)), AppliedRule.NO_PARKING);

        AppliedRule back = JSON.readValue(JSON.writeValueAsString(applied), AppliedRule.class);

        assertThat(back).isEqualTo(applied);
        assertThat(back.validFrom()).isEqualTo("2026-12-28");
        assertThat(back.validTo()).isNull();
    }

    @Test
    void aCopyStoredBeforeThisChangeStillReadsWithNullDates() {
        // the keys of the form stored after ADR 0044 and before ADR 0047: no validFrom, validTo, seasonFrom, seasonTo
        String stored = """
                {"ruleId":"11111111-1111-1111-1111-111111111111","role":"no_parking","scope":"zone","zoneId":"z1","label":"Night ban","priority":10,
                 "vehicleTypes":["car"],"permitRequired":null,"weekdays":[1,2,3],"startTime":"22:00","endTime":"06:00","appliesHolidays":true,
                 "maxMinutes":null,"noParking":true,"dayTypes":["WEEKDAY"],"stages":null,"limitFrom":"ARRIVAL","dailyCap":null}""";

        AppliedRule read = JSON.readValue(stored, AppliedRule.class);

        assertThat(read.label()).isEqualTo("Night ban");
        assertThat(read.dayTypes()).containsExactly("WEEKDAY");
        assertThat(read.validFrom()).isNull();
        assertThat(read.validTo()).isNull();
        assertThat(read.seasonFrom()).isNull();
        assertThat(read.seasonTo()).isNull();
    }

    @Test
    void aCopyStoredBeforeAdr0044StillReadsToo() {
        String stored = """
                {"ruleId":"11111111-1111-1111-1111-111111111111","role":"max_minutes","scope":"site","zoneId":null,"label":"Limit","priority":10,
                 "vehicleTypes":[],"permitRequired":null,"weekdays":[1],"startTime":"08:00","endTime":"18:00","appliesHolidays":false,
                 "maxMinutes":60,"noParking":false}""";

        AppliedRule read = JSON.readValue(stored, AppliedRule.class);

        assertThat(read.maxMinutes()).isEqualTo(60);
        assertThat(read.dayTypes()).isNull();
        assertThat(read.validFrom()).isNull();
    }
}
