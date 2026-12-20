package com.parkview.ruleengine.service.price;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * The price plan of a place (ADR 0045): everything session-service needs to price a stay, with no rules, calendar or network behind it. A
 * snapshot: it is built when a session starts and kept on the session, so a rule changed in the middle of a stay changes nothing for that stay.
 *
 * @param version         format version, 1
 * @param currency        ISO 4217 code of the site, null when the site has none (then the plan is empty: there is no default currency)
 * @param timezone        zone in which the windows and the calendar days are read
 * @param unitSeconds     the length of a billing unit, 60
 * @param holidays        the public holidays (local dates, ISO) of the country of the place, from the day of the start for {@link PricePlanBuilder#HOLIDAY_DAYS} days
 * @param dayTypes        the kind of every day in that span that is not a plain weekday ({@code HOLIDAY} or {@code DAY_BEFORE_HOLIDAY}, as the country's rules decide:
 *                        in Sweden a Sunday or holiday, and the day before one); a day that is not in the map is a {@code WEEKDAY}. Keeps the law of a country
 *                        out of session-service
 * @param pricedByStages  true when some rule of the plan has a fee stage: then the whole stay is priced by the plan
 * @param rules           the rules in the order they are judged
 */
public record PricePlan(int version, String currency, String timezone, int unitSeconds, List<String> holidays, Map<String, String> dayTypes,
                        boolean pricedByStages, List<Rule> rules) {

    /** A rule as the plan carries it; times are {@code HH:mm}, {@code level} is {@code ZONE} or {@code SITE}. */
    public record Rule(String id, String level, int priority, List<Integer> weekdays, List<String> dayTypes, boolean appliesHolidays,
                       String startTime, String endTime, String limitFrom, List<Stage> stages, Integer maxMinutes, BigDecimal dailyCap) {
    }

    /** A stage: {@code minutes} is null for the last one, {@code pricePerHour} is set for a {@code FEE} stage only. */
    public record Stage(Integer minutes, String kind, BigDecimal pricePerHour) {
    }
}
