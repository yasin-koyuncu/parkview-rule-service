package com.parkview.ruleengine.country;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Predicate;

/**
 * What differs from one country to another in parking rules (ADR 0026). The engine itself is country independent: it decides modes, rule
 * selection and the next change; a country module answers only the questions whose answer is a country's law or custom. A thing that exists in
 * other countries too belongs to the engine, not here. The module is chosen by the country of the zone or site ({@code zones.country}), the
 * same field that already selects the holiday calendar.
 */
public interface CountryRules {

    /** ISO 3166-1 alpha-2 code the module is for, upper case. */
    String country();

    /**
     * The kind of day {@code date} is. {@code isHoliday} is the public-holiday test of the country (the {@code HolidayCalendar}); what else
     * counts as a holiday (a Sunday) and which days are "day before" is the module's.
     */
    DayType dayTypeOf(LocalDate date, Predicate<LocalDate> isHoliday);

    /**
     * Whether a plate that was fined {@code earlier} (the fines for the same reason at the same place, newest window only, in no particular order)
     * may be given a new violation, and so a new fine, now. The engine's own block ({@code refine-block-hours}) applies first and in every country;
     * this is what a country's law adds on top of it. Absent a rule of its own a country allows it.
     *
     * @param zone the time zone of the place: a calendar day is the day there
     */
    default boolean mayFineAgain(List<Instant> earlier, Instant now, ZoneId zone) {
        return true;
    }
}
