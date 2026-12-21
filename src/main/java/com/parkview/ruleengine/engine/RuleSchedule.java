package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.value.ZoneRule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * When does a rule's time window apply? Pure logic on the wall-clock time of the zone.
 *
 * <ul>
 *   <li>The window is {@code [start, end)}. An end of {@code 23:59} (the UI default) means "until midnight".
 *       {@code start == end} means the whole day.</li>
 *   <li>{@code end < start} crosses midnight (e.g. 22:00-06:00). The window belongs to the day it
 *       <em>starts</em> on: at Saturday 03:00 the weekday (and holiday status) checked is Friday's.</li>
 *   <li>A legacy rule (no day types) with {@code applies_holidays = false} does not apply when the date of the window start is a public
 *       holiday; with {@code true} holidays make no difference.</li>
 *   <li>A rule with day types (ADR 0044) applies when the kind of the day the window started on (weekday, day before a holiday, holiday:
 *       the module of the country decides) is one of its day types and that day's weekday is in {@code weekdays}; {@code applies_holidays}
 *       is then ignored.</li>
 *   <li>A rule with validity dates or a season (ADR 0047) applies only when the date the window started on is inside them
 *       ({@link ZoneRule#inForceOn}): a night window of the last valid day still runs to its end the next morning, and a rule that starts
 *       tomorrow does not apply to a window that started today.</li>
 * </ul>
 */
final class RuleSchedule {

    private static final LocalTime END_OF_DAY_MARKER = LocalTime.of(23, 59);

    private RuleSchedule() {
    }

    /**
     * Legacy form: a rule with day types is judged with a day that is a public holiday as {@link DayType#HOLIDAY} and every other as
     * {@link DayType#WEEKDAY}; the engine passes the day types of the country of the zone to the other form.
     *
     * @param now       the instant to test, in the zone's timezone (so DST is handled by the wall clock)
     * @param isHoliday public-holiday test for a date in the zone's country
     */
    static boolean applies(ZoneRule rule, ZonedDateTime now, Predicate<LocalDate> isHoliday) {
        return applies(rule, now, isHoliday, date -> isHoliday.test(date) ? DayType.HOLIDAY : DayType.WEEKDAY);
    }

    /**
     * @param now       the instant to test, in the zone's timezone (so DST is handled by the wall clock)
     * @param isHoliday public-holiday test for a date in the zone's country
     * @param dayTypeOf the kind of a day in the zone's country ({@code CountryRules.dayTypeOf})
     */
    static boolean applies(ZoneRule rule, ZonedDateTime now, Predicate<LocalDate> isHoliday, Function<LocalDate, DayType> dayTypeOf) {
        LocalDate windowStart = windowStartDate(rule, now);
        if (windowStart == null) {
            return false;
        }
        // ADR 0047: the dates and the season are tested on the day the window started, like the weekday and the day type
        if (!rule.inForceOn(windowStart)) {
            return false;
        }
        if (!rule.weekdays().contains(windowStart.getDayOfWeek().getValue())) {
            return false;
        }
        if (rule.dayTypes() != null) {
            return rule.dayTypes().contains(dayTypeOf.apply(windowStart));
        }
        return rule.appliesHolidays() || !isHoliday.test(windowStart);
    }

    /**
     * The moment the window occurrence containing {@code now} started, in the zone of {@code now}; null when {@code now} is outside the
     * window. It does not look at weekdays, day types or holidays: ask {@link #applies} for that. A whole-day window starts at midnight.
     */
    static Instant windowStart(ZoneRule rule, ZonedDateTime now) {
        LocalDate date = windowStartDate(rule, now);
        if (date == null) {
            return null;
        }
        if (rule.start().equals(rule.end())) {
            return date.atStartOfDay(now.getZone()).toInstant();
        }
        return date.atTime(rule.start()).atZone(now.getZone()).toInstant();
    }

    /** The date on which the window containing {@code now} started, or null when {@code now} is outside the window. */
    private static LocalDate windowStartDate(ZoneRule rule, ZonedDateTime now) {
        LocalTime time = now.toLocalTime();
        LocalDate today = now.toLocalDate();
        LocalTime start = rule.start();
        LocalTime end = rule.end();

        if (start.equals(end)) {
            return today;
        }
        if (start.isBefore(end)) {
            boolean untilMidnight = end.equals(END_OF_DAY_MARKER);
            boolean inside = !time.isBefore(start) && (untilMidnight || time.isBefore(end));
            return inside ? today : null;
        }
        if (!time.isBefore(start)) {
            return today;
        }
        return time.isBefore(end) ? today.minusDays(1) : null;
    }
}
