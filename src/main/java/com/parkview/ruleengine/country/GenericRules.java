package com.parkview.ruleengine.country;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.function.Predicate;

/** The rules of a country that has no module of its own: a public holiday is a holiday, every other day a weekday. */
@Component
public class GenericRules implements CountryRules {

    @Override
    public String country() {
        return "*";
    }

    @Override
    public DayType dayTypeOf(LocalDate date, Predicate<LocalDate> isHoliday) {
        return isHoliday.test(date) ? DayType.HOLIDAY : DayType.WEEKDAY;
    }
}
