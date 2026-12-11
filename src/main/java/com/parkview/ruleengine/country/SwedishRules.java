package com.parkview.ruleengine.country;

import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Predicate;

/**
 * Swedish parking rules (trafikförordningen 1998:1276, vägmärkesförordningen 2007:90, lag 1984:318 om kontrollavgift vid olovlig parkering).
 *
 * <p>Time signs (T6): figures without brackets are weekdays except the weekday before a Sunday or holiday, figures in brackets that day
 * ("dag före söndag och helgdag", for example a Saturday), red figures Sundays and holidays. So a Sunday is a {@link DayType#HOLIDAY} here,
 * and a day is {@link DayType#DAY_BEFORE_HOLIDAY} when the next day is a Sunday or a public holiday. Midsummer Eve, Christmas Eve and New Year's Eve
 * are weekdays before a holiday and therefore fall out as {@code DAY_BEFORE_HOLIDAY} without a special case.
 */
@Component
public class SwedishRules implements CountryRules {

    /** At most this many fines for the same offence (lag 1976:206 and lag 1984:318, 5 §). */
    public static final int MAX_FINES_PER_OFFENCE = 5;

    @Override
    public String country() {
        return "SE";
    }

    @Override
    public DayType dayTypeOf(LocalDate date, Predicate<LocalDate> isHoliday) {
        if (isOffDay(date, isHoliday)) {
            return DayType.HOLIDAY;
        }
        return isOffDay(date.plusDays(1), isHoliday) ? DayType.DAY_BEFORE_HOLIDAY : DayType.WEEKDAY;
    }

    /**
     * A new fine for the same offence only for each commenced calendar day (the day in the time zone of the place), at most five in all. The
     * six hours between two fines are the engine's own block, so they are not repeated here.
     */
    @Override
    public boolean mayFineAgain(List<Instant> earlier, Instant now, ZoneId zone) {
        if (earlier.size() >= MAX_FINES_PER_OFFENCE) {
            return false;
        }
        LocalDate today = now.atZone(zone).toLocalDate();
        return earlier.stream().noneMatch(at -> !at.atZone(zone).toLocalDate().isBefore(today));
    }

    private static boolean isOffDay(LocalDate date, Predicate<LocalDate> isHoliday) {
        return date.getDayOfWeek() == DayOfWeek.SUNDAY || isHoliday.test(date);
    }
}
