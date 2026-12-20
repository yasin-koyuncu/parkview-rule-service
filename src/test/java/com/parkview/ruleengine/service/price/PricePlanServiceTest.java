package com.parkview.ruleengine.service.price;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.country.CountryRulesRegistry;
import com.parkview.ruleengine.country.GenericRules;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PricePlanServiceTest {

    private final RuleCacheService rules = mock(RuleCacheService.class);
    private final SiteDirectory sites = mock(SiteDirectory.class);
    private final HolidayCalendar holidays = mock(HolidayCalendar.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-11T09:00:00Z"), ZoneOffset.UTC);
    private final PricePlanService service = new PricePlanService(rules, sites, holidays, new CountryRulesRegistry(List.of(), new GenericRules()), clock);

    private static ZoneRule feeRule() {
        return new ZoneRule(UUID.randomUUID(), null, "fee", 100, List.of(), null, Set.of(1, 2, 3, 4, 5, 6, 7), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, true,
                null, false, null, List.of(new RuleStage(null, RuleStage.Kind.FEE, new BigDecimal("10"))), LimitFrom.ARRIVAL, null);
    }

    @Test
    void theZoneIsLookedUpToItsSiteAndThePlanIsBuiltInTheZoneOfThePlace() {
        Place named = Place.of(null, "z1");
        Place resolved = Place.of("site-1", "z1");
        when(rules.resolve(named)).thenReturn(resolved);
        when(rules.placeOf(resolved)).thenReturn(new ZoneInfo(null, 0, "SE", ZoneId.of("Europe/Stockholm")));
        when(rules.rulesOf(resolved)).thenReturn(List.of(feeRule()));
        when(sites.currencyOf("site-1")).thenReturn(Optional.of("SEK"));
        when(holidays.isHoliday(eq("SE"), any())).thenAnswer(i -> i.getArgument(1).equals(LocalDate.of(2026, 12, 25)));

        PricePlan plan = service.planFor(named, null);

        assertThat(plan.currency()).isEqualTo("SEK");
        assertThat(plan.timezone()).isEqualTo("Europe/Stockholm");
        assertThat(plan.pricedByStages()).isTrue();
        assertThat(plan.rules()).hasSize(1);
        // now is 10:00 in Stockholm, so the calendar begins on 11 December and reaches Christmas
        assertThat(plan.holidays()).containsExactly("2026-12-25");
    }

    @Test
    void theCalendarBeginsOnTheLocalDayOfTheStartNotTheUtcDay() {
        Place place = Place.of("site-1", null);
        when(rules.resolve(place)).thenReturn(place);
        when(rules.placeOf(place)).thenReturn(new ZoneInfo(null, 0, "SE", ZoneId.of("Europe/Stockholm")));
        when(rules.rulesOf(place)).thenReturn(List.of());
        when(sites.currencyOf("site-1")).thenReturn(Optional.of("SEK"));
        when(holidays.isHoliday(eq("SE"), any())).thenAnswer(i -> i.getArgument(1).equals(LocalDate.of(2026, 12, 11)));

        // 23:30 UTC on the 11th is 00:30 on the 12th in Stockholm: the calendar begins on the 12th and the 11th is not in it
        PricePlan plan = service.planFor(place, Instant.parse("2026-12-11T23:30:00Z"));
        // 22:30 UTC on the 11th is 23:30 on the 11th in Stockholm: the calendar begins on the 11th
        PricePlan earlier = service.planFor(place, Instant.parse("2026-12-11T22:30:00Z"));

        assertThat(plan.holidays()).isEmpty();
        assertThat(earlier.holidays()).containsExactly("2026-12-11");
    }

    @Test
    void aSiteWithNoCurrencyOrNoRulesGivesAnEmptyPlanAndNeverFails() {
        Place place = Place.of("site-2", null);
        when(rules.resolve(place)).thenReturn(place);
        when(rules.placeOf(place)).thenReturn(ZoneInfo.unknownSite());
        when(rules.rulesOf(place)).thenReturn(List.of(feeRule()));
        when(sites.currencyOf("site-2")).thenReturn(Optional.empty());

        PricePlan plan = service.planFor(place, null);

        assertThat(plan.rules()).isEmpty();
        assertThat(plan.currency()).isNull();
        assertThat(plan.pricedByStages()).isFalse();
    }
}
