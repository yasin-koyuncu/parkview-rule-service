package com.parkview.ruleengine.engine;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.config.RuleEngineProperties;
import com.parkview.ruleengine.country.CountryRulesRegistry;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.country.GenericRules;
import com.parkview.ruleengine.country.SwedishRules;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.engine.ParkingStatusEvaluator.Subject;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParkingStatusEvaluatorTest {

    // Monday 2026-10-12 10:00 Stockholm (CEST)
    private static final Instant MONDAY_10 = Instant.parse("2026-10-12T08:00:00Z");
    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");
    private static final Place PLACE = Place.of("site-1", "zone-1");
    private static final ZoneInfo OPEN_ZONE = ZoneInfo.unknown();

    private final PermitDirectory permits = mock(PermitDirectory.class);
    private final VehicleDirectory vehicles = mock(VehicleDirectory.class);
    private final HolidayCalendar holidays = mock(HolidayCalendar.class);
    private ParkingStatusEvaluator evaluator;

    @BeforeEach
    void setUp() {
        GenericRules generic = new GenericRules();
        var countries = new CountryRulesRegistry(List.of(new SwedishRules(), generic), generic);
        var properties = new RuleEngineProperties(0.85, 0.90, 0.5, 10, 30, 5, 5, 10,
                java.util.Map.of(), 60000, 20, 15, 120, 60000, 10, 5, 15, 600, 6, 60, false, Duration.ofMinutes(15), 90);
        evaluator = new ParkingStatusEvaluator(new RuleResolver(holidays, new EngineMetrics(new SimpleMeterRegistry()), countries),
                permits, vehicles, holidays, countries, properties);
        when(vehicles.lookup(anyString(), anyString())).thenReturn(Optional.empty());
        when(permits.holdsAll(anyString(), anyString(), any(Place.class), any(), any())).thenReturn(true);
    }

    private static Subject subject(Instant startedAt) {
        return new Subject(UUID.randomUUID(), "ABC123", "SE", PLACE, startedAt);
    }

    private ParkingStatus status(List<ZoneRule> rules, ZoneInfo place, Integer price, Instant now) {
        return evaluator.evaluate(subject(now.minus(Duration.ofMinutes(30))), rules, place, price, now);
    }

    private static ZoneInfo zoneWithLimit(int maxMinutes) {
        return new ZoneInfo(null, maxMinutes, "SE", STOCKHOLM);
    }

    private static Rules rule() {
        return Rules.rule();
    }

    @Test
    void aPlaceWithAPriceAndNoRulesIsPaid() {
        ParkingStatus s = status(List.of(), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.pricePerHour()).isEqualTo(20);
        assertThat(s.maxMinutes()).isNull();
        assertThat(s.limitAt()).isNull();
        assertThat(s.nextChange()).isNull();
        assertThat(s.violation()).isNull();
        assertThat(s.dayType()).isEqualTo(DayType.WEEKDAY);
    }

    @Test
    void aPlaceWithoutAPriceIsFreeAndAZeroPriceToo() {
        assertThat(status(List.of(), OPEN_ZONE, null, MONDAY_10).mode()).isEqualTo(ParkingMode.FREE);
        ParkingStatus zero = status(List.of(), OPEN_ZONE, 0, MONDAY_10);
        assertThat(zero.mode()).isEqualTo(ParkingMode.FREE);
        assertThat(zero.pricePerHour()).isNull();
    }

    @Test
    void freeWithALimitIsFreeTimedAndTheLimitIsReachedAtStartPlusTheLimit() {
        Instant started = MONDAY_10.minus(Duration.ofMinutes(20));
        ParkingStatus s = evaluator.evaluate(subject(started), List.of(), zoneWithLimit(120), null, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.FREE_TIMED);
        assertThat(s.maxMinutes()).isEqualTo(120);
        assertThat(s.limitAt()).isEqualTo(started.plus(Duration.ofMinutes(120)));
    }

    @Test
    void aRuleLimitOverridesTheLimitOfThePlace() {
        ZoneRule rule = rule().maxMinutes(60).build();

        ParkingStatus s = status(List.of(rule), zoneWithLimit(240), 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.maxMinutes()).isEqualTo(60);
        assertThat(s.ruleLabel()).isEqualTo("rule");
    }

    @Test
    void aDemandedPermitThePlateHoldsIsPermitOk() {
        ParkingStatus s = status(List.of(rule().permit("Resident").build()), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PERMIT_OK);
        assertThat(s.permitType()).isEqualTo("resident");
    }

    @Test
    void aDemandedPermitThePlateLacksIsPermitMissing() {
        when(permits.holdsAll(anyString(), anyString(), any(Place.class), any(), any())).thenReturn(false);

        ParkingStatus s = status(List.of(rule().permit("disabled").build()), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PERMIT_MISSING);
        assertThat(s.permitType()).isEqualTo("disabled");
    }

    @Test
    void aNoParkingRuleOrAPlaceThatDoesNotAllowParkingIsProhibited() {
        assertThat(status(List.of(rule().noParking().build()), OPEN_ZONE, 20, MONDAY_10).mode()).isEqualTo(ParkingMode.PROHIBITED);
        ZoneInfo closed = new ZoneInfo(null, 0, "SE", STOCKHOLM, false, false);
        assertThat(status(List.of(), closed, 20, MONDAY_10).mode()).isEqualTo(ParkingMode.PROHIBITED);
    }

    @Test
    void theNextChangeIsTheStartOfAProhibitionLaterTheSameDay() {
        // no parking Monday to Friday 16:00-18:00, now Monday 10:00
        ZoneRule rule = rule().noParking().weekdays(1, 2, 3, 4, 5).window("16:00", "18:00").build();

        ParkingStatus s = status(List.of(rule), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.nextChange()).isNotNull();
        assertThat(s.nextChange().at()).isEqualTo(Instant.parse("2026-10-12T14:00:00Z"));
        assertThat(s.nextChange().mode()).isEqualTo(ParkingMode.PROHIBITED);
    }

    @Test
    void whileProhibitedTheNextChangeIsTheEndOfTheProhibition() {
        ZoneRule rule = rule().noParking().weekdays(1, 2, 3, 4, 5).window("16:00", "18:00").build();
        Instant monday17 = Instant.parse("2026-10-12T15:00:00Z");

        ParkingStatus s = status(List.of(rule), OPEN_ZONE, 20, monday17);

        assertThat(s.mode()).isEqualTo(ParkingMode.PROHIBITED);
        assertThat(s.nextChange().at()).isEqualTo(Instant.parse("2026-10-12T16:00:00Z"));
        assertThat(s.nextChange().mode()).isEqualTo(ParkingMode.PAID);
    }

    @Test
    void theNextChangeSkipsTheWeekendWhenTheRuleOnlyAppliesOnWeekdays() {
        ZoneRule rule = rule().noParking().weekdays(1, 2, 3, 4, 5).window("08:00", "18:00").build();
        Instant friday19 = Instant.parse("2026-10-16T17:00:00Z");

        ParkingStatus s = status(List.of(rule), OPEN_ZONE, 20, friday19);

        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.nextChange().at()).isEqualTo(Instant.parse("2026-10-19T06:00:00Z"));
        assertThat(s.nextChange().mode()).isEqualTo(ParkingMode.PROHIBITED);
    }

    @Test
    void aLimitThatEndsAtEveningIsAChangeOfTheLimitWithTheSameMode() {
        // limit of 120 minutes 08:00-18:00, no limit otherwise
        ZoneRule rule = rule().maxMinutes(120).window("08:00", "18:00").build();

        ParkingStatus s = status(List.of(rule), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.maxMinutes()).isEqualTo(120);
        assertThat(s.nextChange().at()).isEqualTo(Instant.parse("2026-10-12T16:00:00Z"));
        assertThat(s.nextChange().mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.nextChange().maxMinutes()).isNull();
    }

    @Test
    void thereIsNoNextChangeWhenNothingChangesInAWeek() {
        // the rule covers the whole week, all day
        ZoneRule rule = rule().maxMinutes(120).build();

        assertThat(status(List.of(rule), OPEN_ZONE, 20, MONDAY_10).nextChange()).isNull();
    }

    @Test
    void theCountryModuleSaysWhichKindOfDayItIs() {
        Instant saturday = Instant.parse("2026-10-17T10:00:00Z");
        Instant sunday = Instant.parse("2026-10-18T10:00:00Z");

        assertThat(status(List.of(), OPEN_ZONE, 20, saturday).dayType()).isEqualTo(DayType.DAY_BEFORE_HOLIDAY);
        assertThat(status(List.of(), OPEN_ZONE, 20, sunday).dayType()).isEqualTo(DayType.HOLIDAY);
        when(holidays.isHoliday("SE", java.time.LocalDate.of(2026, 10, 13))).thenReturn(true);
        assertThat(status(List.of(), OPEN_ZONE, 20, MONDAY_10).dayType()).isEqualTo(DayType.DAY_BEFORE_HOLIDAY);
    }

    @Test
    void thePermitIsAskedOncePerTypeEvenWhenManyMomentsAreLookedAt() {
        ZoneRule rule = rule().permit("resident").weekdays(1, 2, 3, 4, 5).window("08:00", "18:00").build();
        ZoneRule other = rule().id("00000000-0000-0000-0000-0000000000a2").noParking().weekdays(6, 7).build();

        status(List.of(rule, other), OPEN_ZONE, 20, MONDAY_10);

        verify(permits, times(1)).holdsAll(anyString(), anyString(), any(Place.class), any(), any());
    }

    @Test
    void noPermitIsAskedWhenNoRuleDemandsOne() {
        status(List.of(rule().maxMinutes(60).build()), OPEN_ZONE, 20, MONDAY_10);

        verify(permits, never()).holdsAll(anyString(), anyString(), any(Place.class), any(), any());
    }

    // ---- day types and stages (ADR 0044) ------------------------------------------------------

    private static ZoneRule stageRule(java.util.Set<DayType> dayTypes, List<com.parkview.ruleengine.domain.value.RuleStage> stages,
                                      com.parkview.ruleengine.domain.type.LimitFrom limitFrom) {
        return new ZoneRule(UUID.randomUUID(), "zone-1", "Disc", 100, List.of(), null, java.util.Set.of(1, 2, 3, 4, 5, 6, 7),
                java.time.LocalTime.of(8, 0), java.time.LocalTime.of(18, 0), true, null, false, dayTypes, stages, limitFrom, null);
    }

    private static List<com.parkview.ruleengine.domain.value.RuleStage> discThenOver(int minutes) {
        return List.of(new com.parkview.ruleengine.domain.value.RuleStage(minutes, com.parkview.ruleengine.domain.value.RuleStage.Kind.DISC, null),
                new com.parkview.ruleengine.domain.value.RuleStage(null, com.parkview.ruleengine.domain.value.RuleStage.Kind.OVER, null));
    }

    @Test
    void aRuleWithDayTypesOnlyAppliesOnThoseDays() {
        ZoneRule weekdayDisc = stageRule(java.util.Set.of(DayType.WEEKDAY), discThenOver(120), null);
        Instant saturday = Instant.parse("2026-10-10T08:00:00Z");

        assertThat(status(List.of(weekdayDisc), OPEN_ZONE, null, MONDAY_10).maxMinutes()).isEqualTo(120);
        assertThat(status(List.of(weekdayDisc), OPEN_ZONE, null, saturday).maxMinutes()).isNull();
    }

    @Test
    void aRuleWithStagesAndNoOverLiftsTheLimitOfThePlace() {
        List<com.parkview.ruleengine.domain.value.RuleStage> free = List.of(
                new com.parkview.ruleengine.domain.value.RuleStage(null, com.parkview.ruleengine.domain.value.RuleStage.Kind.FREE, null));

        ParkingStatus s = status(List.of(stageRule(java.util.Set.of(DayType.WEEKDAY), free, null)), zoneWithLimit(60), null, MONDAY_10);

        assertThat(s.maxMinutes()).isNull();
        assertThat(s.mode()).isEqualTo(ParkingMode.FREE);
    }

    @Test
    void aLimitCountedFromTheWindowStartEndsALimitAfterTheWindowOpened() {
        ZoneRule rule = stageRule(java.util.Set.of(DayType.WEEKDAY), discThenOver(120), com.parkview.ruleengine.domain.type.LimitFrom.WINDOW_START);
        Instant arrivedBeforeTheWindow = Instant.parse("2026-10-12T04:00:00Z"); // 06:00 Stockholm, the window opens at 08:00 (06:00Z)
        Instant arrivedAfterTheWindowOpened = Instant.parse("2026-10-12T07:00:00Z"); // 09:00 Stockholm

        ParkingStatus early = evaluator.evaluate(subject(arrivedBeforeTheWindow), List.of(rule), OPEN_ZONE, null, MONDAY_10);
        ParkingStatus late = evaluator.evaluate(subject(arrivedAfterTheWindowOpened), List.of(rule), OPEN_ZONE, null, MONDAY_10);

        assertThat(early.limitAt()).isEqualTo(Instant.parse("2026-10-12T08:00:00Z"));
        assertThat(late.limitAt()).isEqualTo(Instant.parse("2026-10-12T09:00:00Z"));
    }

    // ---- a rule with validity dates (ADR 0047)

    @Test
    void aBanThatStartsInAFewDaysIsTheNextChangeAndNotTheStatusNow() {
        // Monday 2026-10-12 10:00; the ban holds from Wednesday 14 October, all day
        ZoneRule ban = rule().noParking().validity("2026-10-14", null).build();

        ParkingStatus s = status(List.of(ban), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.nextChange()).isNotNull();
        assertThat(s.nextChange().mode()).isEqualTo(ParkingMode.PROHIBITED);
        assertThat(s.nextChange().at()).isEqualTo(java.time.LocalDate.of(2026, 10, 14).atStartOfDay(STOCKHOLM).toInstant());
    }

    @Test
    void aBanThatEndedYesterdayIsNotTheStatusAndNotTheNextChange() {
        ZoneRule ban = rule().noParking().validity(null, "2026-10-11").build();

        ParkingStatus s = status(List.of(ban), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.nextChange()).isNull();
    }

    @Test
    void aBanThatEndsAfterTodayChangesTheModeAtMidnightAfterItsLastDay() {
        ZoneRule ban = rule().noParking().validity(null, "2026-10-13").build();

        ParkingStatus s = status(List.of(ban), OPEN_ZONE, 20, MONDAY_10);

        assertThat(s.mode()).isEqualTo(ParkingMode.PROHIBITED);
        assertThat(s.nextChange()).isNotNull();
        assertThat(s.nextChange().mode()).isEqualTo(ParkingMode.PAID);
        assertThat(s.nextChange().at()).isEqualTo(java.time.LocalDate.of(2026, 10, 14).atStartOfDay(STOCKHOLM).toInstant());
    }
}
