package com.parkview.ruleengine.service.price;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.country.CountryRules;
import com.parkview.ruleengine.country.CountryRulesRegistry;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.function.Predicate;

/** The price plan of a place at a moment (ADR 0045), from the rules in the rule cache, the site's currency and the holiday calendar of its country. */
@Service
@RequiredArgsConstructor
public class PricePlanService {

    private final RuleCacheService rules;
    private final SiteDirectory sites;
    private final HolidayCalendar holidays;
    private final CountryRulesRegistry countries;
    private final Clock clock;

    /**
     * @param at the start of the stay; null is now. The calendar of the plan begins on that day in the time zone of the place.
     * @return the plan, never null: a place without rules (or without a currency) gets an empty plan
     */
    public PricePlan planFor(Place requested, Instant at) {
        Place place = rules.resolve(requested);
        ZoneInfo info = rules.placeOf(place);
        String currency = place.siteId() == null ? null : sites.currencyOf(place.siteId()).orElse(null);
        Instant start = at == null ? clock.instant() : at;
        Predicate<LocalDate> isHoliday = day -> holidays.isHoliday(info.country(), day);
        CountryRules country = countries.forCountry(info.country());
        return PricePlanBuilder.build(place, currency, info.timezone().getId(), rules.rulesOf(place), isHoliday,
                day -> country.dayTypeOf(day, isHoliday), start.atZone(info.timezone()).toLocalDate());
    }
}
