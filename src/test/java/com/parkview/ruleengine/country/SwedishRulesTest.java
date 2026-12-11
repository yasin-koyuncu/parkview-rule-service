package com.parkview.ruleengine.country;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

class SwedishRulesTest {

    private static final Set<LocalDate> HOLIDAYS = Set.of(
            LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 26), LocalDate.of(2027, 1, 1), LocalDate.of(2026, 6, 20));
    private static final Predicate<LocalDate> IS_HOLIDAY = HOLIDAYS::contains;

    private final SwedishRules rules = new SwedishRules();

    @Test
    void anOrdinaryWeekdayIsAWeekday() {
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 10, 12), IS_HOLIDAY)).isEqualTo(DayType.WEEKDAY);
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 10, 15), IS_HOLIDAY)).isEqualTo(DayType.WEEKDAY);
    }

    @Test
    void aSaturdayIsTheDayBeforeASunday() {
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 10, 17), IS_HOLIDAY)).isEqualTo(DayType.DAY_BEFORE_HOLIDAY);
    }

    @Test
    void aSundayIsAHoliday() {
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 10, 18), IS_HOLIDAY)).isEqualTo(DayType.HOLIDAY);
    }

    @Test
    void aWeekdayBeforeAPublicHolidayIsTheDayBefore() {
        // Christmas Eve is a Thursday, Christmas Day (a public holiday) follows
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 12, 24), IS_HOLIDAY)).isEqualTo(DayType.DAY_BEFORE_HOLIDAY);
        // New Year's Eve, a Thursday
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 12, 31), IS_HOLIDAY)).isEqualTo(DayType.DAY_BEFORE_HOLIDAY);
    }

    @Test
    void aPublicHolidayOnAWeekdayIsAHoliday() {
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 12, 25), IS_HOLIDAY)).isEqualTo(DayType.HOLIDAY);
    }

    @Test
    void aHolidaySaturdayIsAHolidayNotTheDayBefore() {
        // Midsummer Day 2026-06-20 is a Saturday
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 6, 20), IS_HOLIDAY)).isEqualTo(DayType.HOLIDAY);
        // Midsummer Eve is the Friday before it
        assertThat(rules.dayTypeOf(LocalDate.of(2026, 6, 19), IS_HOLIDAY)).isEqualTo(DayType.DAY_BEFORE_HOLIDAY);
    }

    @Test
    void theRegistryUsesTheModuleOfTheCountryAndTheGenericRulesOtherwise() {
        GenericRules generic = new GenericRules();
        var registry = new CountryRulesRegistry(java.util.List.of(rules, generic), generic);

        assertThat(registry.forCountry("SE")).isSameAs(rules);
        assertThat(registry.forCountry("se")).isSameAs(rules);
        assertThat(registry.forCountry("NO")).isSameAs(generic);
        assertThat(registry.forCountry(null)).isSameAs(generic);
        // the generic rules know no Sunday and no day before
        assertThat(generic.dayTypeOf(LocalDate.of(2026, 10, 18), IS_HOLIDAY)).isEqualTo(DayType.WEEKDAY);
        assertThat(generic.dayTypeOf(LocalDate.of(2026, 12, 25), IS_HOLIDAY)).isEqualTo(DayType.HOLIDAY);
    }

    private static final ZoneId STOCKHOLM = ZoneId.of("Europe/Stockholm");
    // Wednesday 2026-10-14 10:00 in Stockholm
    private static final Instant NOW = Instant.parse("2026-10-14T08:00:00Z");

    @Test
    void aFineTodayBlocksAnotherOneTodayEvenWhenSixHoursHavePassed() {
        // 02:00 local time, eight hours ago: the same calendar day
        assertThat(rules.mayFineAgain(List.of(Instant.parse("2026-10-14T00:00:00Z")), NOW, STOCKHOLM)).isFalse();
    }

    @Test
    void aFineOnAnEarlierCalendarDayDoesNotBlockEvenWhenItIsRecent() {
        // 23:30 local time the evening before, ten and a half hours ago
        assertThat(rules.mayFineAgain(List.of(Instant.parse("2026-10-13T21:30:00Z")), NOW, STOCKHOLM)).isTrue();
    }

    @Test
    void theCalendarDayIsTheDayOfThePlaceNotOfUtc() {
        // 00:30 local time is 22:30 UTC the day before: today in Stockholm
        assertThat(rules.mayFineAgain(List.of(Instant.parse("2026-10-13T22:30:00Z")), NOW, STOCKHOLM)).isFalse();
        assertThat(rules.mayFineAgain(List.of(Instant.parse("2026-10-13T22:30:00Z")), NOW, ZoneId.of("UTC"))).isTrue();
    }

    @Test
    void atMostFiveFinesForTheSameOffence() {
        List<Instant> four = List.of(Instant.parse("2026-10-10T08:00:00Z"), Instant.parse("2026-10-11T08:00:00Z"),
                Instant.parse("2026-10-12T08:00:00Z"), Instant.parse("2026-10-13T08:00:00Z"));
        assertThat(rules.mayFineAgain(four, NOW, STOCKHOLM)).isTrue();
        List<Instant> five = List.of(Instant.parse("2026-10-09T08:00:00Z"), four.get(0), four.get(1), four.get(2), four.get(3));
        assertThat(rules.mayFineAgain(five, NOW, STOCKHOLM)).isFalse();
    }

    @Test
    void noEarlierFineAllowsIt() {
        assertThat(rules.mayFineAgain(List.of(), NOW, STOCKHOLM)).isTrue();
    }

    @Test
    void anotherCountryHasNoSuchRuleUnlessItAddsOne() {
        assertThat(new GenericRules().mayFineAgain(List.of(Instant.parse("2026-10-14T00:00:00Z")), NOW, STOCKHOLM)).isTrue();
    }
}
