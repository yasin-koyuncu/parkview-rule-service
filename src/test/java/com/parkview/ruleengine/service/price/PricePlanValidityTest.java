package com.parkview.ruleengine.service.price;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.MonthDay;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validity dates and seasons in the price plan (ADR 0047, point 5): a rule is in the plan when it is in force on the local day of the start, the plan
 * carries no dates, so a stay that runs across a change date keeps the rules of the day it started.
 */
class PricePlanValidityTest {

    private static final UUID OLD = new UUID(0, 1);
    private static final UUID NEW = new UUID(0, 2);
    private static final Place PLACE = Place.of("site-1", "z1");

    private static ZoneRule fee(UUID id, int pricePerHour, LocalDate from, LocalDate to, MonthDay seasonFrom, MonthDay seasonTo) {
        return new ZoneRule(id, "z1", "rule", 100, List.of(), null, Set.of(1, 2, 3, 4, 5, 6, 7), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, true, null, false,
                null, List.of(new RuleStage(null, RuleStage.Kind.FEE, new BigDecimal(pricePerHour))), LimitFrom.ARRIVAL, null, from, to, seasonFrom, seasonTo);
    }

    private static PricePlan plan(LocalDate start, ZoneRule... rules) {
        return PricePlanBuilder.build(PLACE, "SEK", "Europe/Stockholm", List.of(rules), d -> false, d -> DayType.WEEKDAY, start);
    }

    private static List<String> ids(PricePlan plan) {
        return plan.rules().stream().map(PricePlan.Rule::id).toList();
    }

    /** The old price ends on 27 December and the new one starts on 28 December: a planned change as two rows. */
    private final ZoneRule oldPrice = fee(OLD, 10, null, LocalDate.of(2026, 12, 27), null, null);
    private final ZoneRule newPrice = fee(NEW, 20, LocalDate.of(2026, 12, 28), null, null, null);

    @Test
    void aPlanBuiltBeforeTheChangeDateHasTheOldRuleOnly() {
        PricePlan plan = plan(LocalDate.of(2026, 12, 27), oldPrice, newPrice);

        assertThat(ids(plan)).containsExactly(OLD.toString());
        assertThat(plan.pricedByStages()).isTrue();
    }

    @Test
    void aPlanBuiltOnTheChangeDateHasTheNewRuleOnly() {
        PricePlan plan = plan(LocalDate.of(2026, 12, 28), oldPrice, newPrice);

        assertThat(ids(plan)).containsExactly(NEW.toString());
    }

    @Test
    void aStayThatStartsOnTheLastDayKeepsTheOldRuleThoughItRunsIntoTheNewDay() {
        // the plan is fixed by the local day of the start; it carries no dates, so nothing in it changes at midnight
        PricePlan plan = plan(LocalDate.of(2026, 12, 27), oldPrice, newPrice);

        assertThat(plan.version()).isEqualTo(1);
        assertThat(plan.rules()).singleElement().satisfies(rule -> {
            assertThat(rule.id()).isEqualTo(OLD.toString());
            assertThat(rule.stages()).singleElement().satisfies(stage -> assertThat(stage.pricePerHour()).isEqualByComparingTo("10"));
        });
    }

    @Test
    void aPlanBuiltLongAfterBothDatesHasTheOpenEndedRuleOnly() {
        assertThat(ids(plan(LocalDate.of(2027, 6, 1), oldPrice, newPrice))).containsExactly(NEW.toString());
    }

    @Test
    void aPlanBuiltBeforeAnyRuleIsInForceIsEmptyAndNotPriced() {
        PricePlan plan = plan(LocalDate.of(2026, 12, 1), newPrice);

        assertThat(plan.rules()).isEmpty();
        assertThat(plan.pricedByStages()).isFalse();
    }

    @Test
    void theLastDayAndTheFirstDayAreInclusive() {
        ZoneRule oneDay = fee(OLD, 10, LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 28), null, null);

        assertThat(ids(plan(LocalDate.of(2026, 12, 27), oneDay))).isEmpty();
        assertThat(ids(plan(LocalDate.of(2026, 12, 28), oneDay))).containsExactly(OLD.toString());
        assertThat(ids(plan(LocalDate.of(2026, 12, 29), oneDay))).isEmpty();
    }

    @Test
    void aSeasonOverNewYearIsTestedOnTheDayOfTheStart() {
        ZoneRule winter = fee(OLD, 10, null, null, MonthDay.of(11, 1), MonthDay.of(3, 31));

        assertThat(ids(plan(LocalDate.of(2026, 10, 31), winter))).isEmpty();
        assertThat(ids(plan(LocalDate.of(2026, 11, 1), winter))).containsExactly(OLD.toString());
        assertThat(ids(plan(LocalDate.of(2027, 1, 15), winter))).containsExactly(OLD.toString());
        assertThat(ids(plan(LocalDate.of(2027, 3, 31), winter))).containsExactly(OLD.toString());
        assertThat(ids(plan(LocalDate.of(2027, 4, 1), winter))).isEmpty();
    }

    @Test
    void aRuleOutOfForceDoesNotShadowTheRuleBehindIt() {
        // the old rule would be judged first (priority 50) and decide the stay; out of force it must not be in the plan at all
        ZoneRule ended = new ZoneRule(OLD, "z1", "ended", 50, List.of(), null, Set.of(1, 2, 3, 4, 5, 6, 7), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, true, 30, false,
                null, null, LimitFrom.ARRIVAL, null, null, LocalDate.of(2026, 12, 27), null, null);
        ZoneRule behind = fee(NEW, 20, null, null, null, null);

        assertThat(ids(plan(LocalDate.of(2026, 12, 28), ended, behind))).containsExactly(NEW.toString());
        assertThat(ids(plan(LocalDate.of(2026, 12, 27), ended, behind))).containsExactly(OLD.toString(), NEW.toString());
    }

    @Test
    void aRuleWithoutDatesIsInEveryPlan() {
        ZoneRule always = fee(OLD, 10, null, null, null, null);

        assertThat(ids(plan(LocalDate.of(2026, 1, 1), always))).containsExactly(OLD.toString());
        assertThat(ids(plan(LocalDate.of(2060, 7, 15), always))).containsExactly(OLD.toString());
    }
}
