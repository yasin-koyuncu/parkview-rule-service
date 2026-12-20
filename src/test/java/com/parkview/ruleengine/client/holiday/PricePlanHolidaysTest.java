package com.parkview.ruleengine.client.holiday;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.country.SwedishRules;
import com.parkview.ruleengine.service.price.PricePlan;
import com.parkview.ruleengine.service.price.PricePlanBuilder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The {@code holidayChecks} of {@code stage-price-cases.json} (ADR 0045): the calendar a price plan carries is the one the rules are judged with. */
class PricePlanHolidaysTest {

    private static JsonNode load() {
        try (InputStream in = PricePlanHolidaysTest.class.getResourceAsStream("/stage-price-cases.json")) {
            return JsonMapper.builder().build().readTree(in).get("holidayChecks");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theCalendarOfThePlanIsTheHolidaysOfTheCountryFromTheDayOfTheStart() {
        JsonNode check = load();
        LocalDate from = LocalDate.parse(check.get("start").asString());
        JollydayHolidayCalendar calendar = new JollydayHolidayCalendar();

        java.util.function.Predicate<LocalDate> isHoliday = day -> calendar.isHoliday(check.get("country").asString(), day);
        SwedishRules sweden = new SwedishRules();

        PricePlan plan = PricePlanBuilder.build(Place.of("site-1", null), "SEK", "Europe/Stockholm", List.of(), isHoliday,
                day -> sweden.dayTypeOf(day, isHoliday), from);

        check.get("contain").forEach(d -> assertThat(plan.holidays()).contains(d.asString()));
        check.get("absent").forEach(d -> assertThat(plan.holidays()).doesNotContain(d.asString()));
        check.get("dayTypes").properties().forEach(entry -> entry.getValue().forEach(d ->
                assertThat(plan.dayTypes().getOrDefault(d.asString(), "WEEKDAY")).as(d.asString()).isEqualTo(entry.getKey())));
        assertThat(plan.dayTypes()).doesNotContainValue("WEEKDAY");
        assertThat(plan.holidays()).allSatisfy(d ->
                assertThat(LocalDate.parse(d)).isBetween(from, from.plusDays(PricePlanBuilder.HOLIDAY_DAYS - 1)));
    }
}
