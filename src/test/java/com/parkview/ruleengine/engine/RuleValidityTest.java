package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.country.CountryRulesRegistry;
import com.parkview.ruleengine.country.GenericRules;
import com.parkview.ruleengine.country.SwedishRules;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.domain.type.VehicleClass;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Validity dates and seasons of a rule (ADR 0047): {@code ZoneRule.inForceOn} and the resolver, which tests them on the day the window started.
 * All times are local times in Stockholm.
 */
class RuleValidityTest {

    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");
    private static final ZoneInfo ZONE = ZoneInfo.unknown();

    private final HolidayCalendar holidays = mock(HolidayCalendar.class);
    private final VehicleDirectory directory = mock(VehicleDirectory.class);
    private RuleResolver resolver;

    @BeforeEach
    void setUp() {
        GenericRules generic = new GenericRules();
        resolver = new RuleResolver(holidays, new EngineMetrics(new SimpleMeterRegistry()),
                new CountryRulesRegistry(List.of(new SwedishRules(), generic), generic));
        when(directory.lookup(anyString(), anyString())).thenReturn(Optional.empty());
        when(holidays.isHoliday(anyString(), any(LocalDate.class))).thenReturn(false);
    }

    private static Instant at(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(STOCKHOLM).toInstant();
    }

    private RuleOutcome resolve(String localDateTime, ZoneRule... rules) {
        return resolver.resolve(List.of(rules), ZONE, at(localDateTime), new VehicleContext("ABC123", VehicleClass.CAR, "SE", directory, true));
    }

    private static ZoneRule limit30(Rules rule) {
        return rule.maxMinutes(30).build();
    }

    // ---- the resolver, on the day the window started

    @Test
    void aRuleThatStartsTomorrowDoesNotApplyToday() {
        ZoneRule rule = limit30(Rules.rule().validity("2026-12-28", null));

        assertThat(resolve("2026-12-27T10:00", rule).maxMinutes()).isZero();
        assertThat(resolve("2026-12-27T23:59", rule).maxMinutes()).isZero();
        assertThat(resolve("2026-12-28T00:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2026-12-28T10:00", rule).maxMinutes()).isEqualTo(30);
    }

    @Test
    void aRuleThatEndedYesterdayDoesNotApplyToday() {
        ZoneRule rule = limit30(Rules.rule().validity(null, "2026-12-27"));

        assertThat(resolve("2026-12-27T10:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2026-12-28T10:00", rule).maxMinutes()).isZero();
    }

    @Test
    void theLastDayIsInclusive() {
        ZoneRule rule = limit30(Rules.rule().validity("2026-12-28", "2026-12-28"));

        assertThat(resolve("2026-12-27T23:59", rule).maxMinutes()).isZero();
        assertThat(resolve("2026-12-28T00:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2026-12-28T22:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2026-12-29T00:00", rule).maxMinutes()).isZero();
    }

    @Test
    void aNightWindowOfTheLastValidDayStillRunsToItsEndTheNextMorning() {
        ZoneRule ban = Rules.rule().noParking().window("22:00", "06:00").validity(null, "2027-03-31").build();

        assertThat(resolve("2027-03-31T23:00", ban).noParking()).isTrue();
        // the window started on 31 March, the last valid day: it holds until 06:00 on 1 April
        assertThat(resolve("2027-04-01T01:00", ban).noParking()).isTrue();
        assertThat(resolve("2027-04-01T05:59", ban).noParking()).isTrue();
        assertThat(resolve("2027-04-01T06:00", ban).noParking()).isFalse();
        // the window of 1 April started after the last valid day
        assertThat(resolve("2027-04-01T23:00", ban).noParking()).isFalse();
        assertThat(resolve("2027-04-02T01:00", ban).noParking()).isFalse();
    }

    @Test
    void aNightWindowThatStartedBeforeTheFirstValidDayDoesNotApplyAfterMidnight() {
        ZoneRule ban = Rules.rule().noParking().window("22:00", "06:00").validity("2026-12-28", null).build();

        assertThat(resolve("2026-12-27T23:00", ban).noParking()).isFalse();
        // the window that started on 27 December is not in force, although the morning after is already the first valid day
        assertThat(resolve("2026-12-28T01:00", ban).noParking()).isFalse();
        assertThat(resolve("2026-12-28T23:00", ban).noParking()).isTrue();
        assertThat(resolve("2026-12-29T01:00", ban).noParking()).isTrue();
    }

    @ParameterizedTest(name = "season 11-01..03-31 on {0}: {1}")
    @CsvSource({
            "2026-10-31T12:00, false",
            "2026-11-01T12:00, true",
            "2026-12-24T12:00, true",
            "2026-12-31T12:00, true",
            "2027-01-01T12:00, true",
            "2027-03-31T12:00, true",
            "2027-04-01T12:00, false",
            "2027-07-15T12:00, false",
            "2027-11-01T12:00, true"
    })
    void aSeasonOverNewYearIsInclusiveOnBothEnds(String when, boolean applies) {
        ZoneRule rule = limit30(Rules.rule().season("11-01", "03-31"));

        assertThat(resolve(when, rule).maxMinutes()).isEqualTo(applies ? 30 : 0);
    }

    @ParameterizedTest(name = "season 06-01..08-31 on {0}: {1}")
    @CsvSource({
            "2027-05-31T12:00, false",
            "2027-06-01T12:00, true",
            "2027-08-31T12:00, true",
            "2027-09-01T12:00, false",
            "2027-12-24T12:00, false"
    })
    void aSeasonInsideTheYear(String when, boolean applies) {
        ZoneRule rule = limit30(Rules.rule().season("06-01", "08-31"));

        assertThat(resolve(when, rule).maxMinutes()).isEqualTo(applies ? 30 : 0);
    }

    @Test
    void aSeasonOfOneDay() {
        ZoneRule rule = limit30(Rules.rule().season("12-24", "12-24"));

        assertThat(resolve("2026-12-23T12:00", rule).maxMinutes()).isZero();
        assertThat(resolve("2026-12-24T12:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2026-12-25T12:00", rule).maxMinutes()).isZero();
    }

    @Test
    void aNightWindowIsTestedAgainstTheSeasonOnTheDayItStarted() {
        ZoneRule ban = Rules.rule().noParking().window("22:00", "06:00").season("11-01", "03-31").build();

        // started on 31 March (in the season) and runs into 1 April (outside it)
        assertThat(resolve("2027-04-01T02:00", ban).noParking()).isTrue();
        // started on 31 October (outside it) and runs into 1 November (inside it)
        assertThat(resolve("2026-11-01T02:00", ban).noParking()).isFalse();
        assertThat(resolve("2026-11-01T23:00", ban).noParking()).isTrue();
    }

    @Test
    void datesAndSeasonMustBothHold() {
        ZoneRule rule = limit30(Rules.rule().validity("2026-12-28", "2028-03-31").season("11-01", "03-31"));

        assertThat(resolve("2026-12-24T12:00", rule).maxMinutes()).isZero();     // in the season, before the first day
        assertThat(resolve("2027-01-10T12:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2027-07-10T12:00", rule).maxMinutes()).isZero();     // inside the dates, outside the season
        assertThat(resolve("2028-04-10T12:00", rule).maxMinutes()).isZero();     // in neither
        assertThat(resolve("2028-12-24T12:00", rule).maxMinutes()).isZero();     // in the season, after the last day
    }

    @Test
    void noDatesAndNoSeasonMeansEveryDay() {
        ZoneRule rule = limit30(Rules.rule());

        assertThat(rule.hasValidity()).isFalse();
        assertThat(resolve("2026-01-01T12:00", rule).maxMinutes()).isEqualTo(30);
        assertThat(resolve("2060-07-15T12:00", rule).maxMinutes()).isEqualTo(30);
    }

    @Test
    void aRuleOutOfForceLeavesTheNextRuleToDecide() {
        ZoneRule ended = Rules.rule().id("00000000-0000-0000-0000-00000000000a").priority(10).maxMinutes(15).validity(null, "2026-12-27").build();
        ZoneRule next = Rules.rule().id("00000000-0000-0000-0000-00000000000b").priority(10).maxMinutes(60).validity("2026-12-28", null).build();

        assertThat(resolve("2026-12-27T10:00", ended, next).maxMinutes()).isEqualTo(15);
        assertThat(resolve("2026-12-28T10:00", ended, next).maxMinutes()).isEqualTo(60);
        assertThat(resolve("2026-12-28T10:00", ended, next).maxMinutesRule()).isSameAs(next);
    }

    @Test
    void aHalfSeasonIsNeverInForce() {
        // mapping-service refuses it and the directory skips such a row; built by hand the rule must not apply on every day
        ZoneRule onlyStart = limit30(Rules.rule().season("11-01", null));
        ZoneRule onlyEnd = limit30(Rules.rule().season(null, "03-31"));

        assertThat(resolve("2026-12-24T12:00", onlyStart).maxMinutes()).isZero();
        assertThat(resolve("2026-12-24T12:00", onlyEnd).maxMinutes()).isZero();
    }

    @Test
    void aBackwardsRangeIsNeverInForce() {
        ZoneRule rule = limit30(Rules.rule().validity("2026-12-28", "2026-12-27"));

        for (String day : List.of("2026-12-26", "2026-12-27", "2026-12-28", "2026-12-29")) {
            assertThat(rule.inForceOn(LocalDate.parse(day))).as(day).isFalse();
        }
    }

    // ---- inForceOn itself

    @Test
    void the29thOfFebruaryCountsAs28thInTheSeasonTest() {
        ZoneRule endsInFebruary = Rules.rule().season("11-01", "02-28").build();
        ZoneRule startsInFebruary = Rules.rule().season("02-28", "03-31").build();
        ZoneRule springOnly = Rules.rule().season("03-01", "05-31").build();

        LocalDate leapDay = LocalDate.of(2028, 2, 29);
        assertThat(endsInFebruary.inForceOn(leapDay)).isTrue();
        assertThat(startsInFebruary.inForceOn(leapDay)).isTrue();
        assertThat(springOnly.inForceOn(leapDay)).isFalse();
        assertThat(endsInFebruary.inForceOn(LocalDate.of(2028, 3, 1))).isFalse();
    }

    @Test
    void aValidityDateOnALeapDayIsAnOrdinaryDate() {
        ZoneRule rule = Rules.rule().validity("2028-02-29", "2028-02-29").build();

        assertThat(rule.inForceOn(LocalDate.of(2028, 2, 28))).isFalse();
        assertThat(rule.inForceOn(LocalDate.of(2028, 2, 29))).isTrue();
        assertThat(rule.inForceOn(LocalDate.of(2028, 3, 1))).isFalse();
    }
}
