package com.parkview.ruleengine.service.price;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.List;
import java.util.function.Predicate;

/**
 * Builds the {@link PricePlan} of a place from its rules (ADR 0045). Pure: the rules, the holiday test and the start day are arguments.
 *
 * <p>What goes in: an enabled rule of the zone of the place or of its site that decides the stay (it has stages, or a stay limit above zero), applies
 * to every vehicle and needs no permit, and is not a ban. A rule that decides the stay but has no stages is in the plan and is not priced: it shadows
 * what is behind it, as it does in {@code RuleResolver}. The order is the order of judging: priority ascending, a zone rule before a site rule at equal
 * priority, then the id. A rule with validity dates or a season is in the plan only when it is in force on the day of the start (ADR 0047).
 */
public final class PricePlanBuilder {

    static final int VERSION = 1;
    static final int UNIT_SECONDS = 60;
    /** How far ahead the calendar reaches; a stay beyond it is priced as if no public holiday followed. */
    public static final int HOLIDAY_DAYS = 400;   // also the span of the day types

    private static final Comparator<ZoneRule> JUDGING_ORDER =
            Comparator.comparingInt(ZoneRule::priority).thenComparing(ZoneRule::isSiteRule).thenComparing(ZoneRule::id);

    private PricePlanBuilder() {
    }

    /**
     * @param currency   ISO 4217 code of the site, null or blank when it has none: the plan is then empty
     * @param rules      the enabled rules read for the place, zone and site rules in any order; rules of other zones are ignored
     * @param isHoliday  the public-holiday test of the country of the place
     * @param dayTypeOf  the kind of a day in the country of the place ({@code CountryRules.dayTypeOf} with the holiday test)
     * @param from       the local day of the start; the calendar runs from it
     */
    public static PricePlan build(Place place, String currency, String timezone, List<ZoneRule> rules, Predicate<LocalDate> isHoliday,
                                  Function<LocalDate, DayType> dayTypeOf, LocalDate from) {
        if (currency == null || currency.isBlank()) {
            return new PricePlan(VERSION, null, timezone, UNIT_SECONDS, List.of(), Map.of(), false, List.of());
        }
        List<PricePlan.Rule> kept = rules.stream()
                .filter(r -> r.zoneId() == null || r.zoneId().equals(place.zoneId()))
                .filter(r -> isPartOfPlan(r, from))
                .sorted(JUDGING_ORDER)
                .map(PricePlanBuilder::toPlanRule)
                .toList();
        boolean priced = kept.stream().anyMatch(r -> r.stages() != null && r.stages().stream().anyMatch(s -> "FEE".equals(s.kind())));
        List<String> holidays = new ArrayList<>();
        Map<String, String> dayTypes = new LinkedHashMap<>();
        for (int i = 0; i < HOLIDAY_DAYS; i++) {
            LocalDate day = from.plusDays(i);
            if (isHoliday.test(day)) {
                holidays.add(day.toString());
            }
            DayType type = dayTypeOf.apply(day);
            if (type != DayType.WEEKDAY) {
                dayTypes.put(day.toString(), type.name());
            }
        }
        return new PricePlan(VERSION, currency.trim().toUpperCase(java.util.Locale.ROOT), timezone, UNIT_SECONDS, List.copyOf(holidays),
                dayTypes, priced, kept);
    }

    /**
     * A rule is in the plan when it is in force on the local day of the start (ADR 0047, point 5): a rule that starts tomorrow is not in the
     * plan of a stay that starts today, and a rule that ended yesterday is not either. The plan carries no dates (version 1), so the plan of a
     * stay is fixed by the day it started: a stay that runs across a change date keeps the old rules to its end, which is what the driver was
     * shown at the start (ADR 0045).
     */
    private static boolean isPartOfPlan(ZoneRule r, LocalDate from) {
        return r.inForceOn(from)
                && !r.noParking()
                && r.definesMaxMinutes()
                && (r.vehicleTypes() == null || r.vehicleTypes().isEmpty())
                && !r.definesPermit();
    }

    private static PricePlan.Rule toPlanRule(ZoneRule r) {
        List<PricePlan.Stage> stages = r.stages() == null ? null
                : r.stages().stream().map(s -> new PricePlan.Stage(s.minutes(), s.kind().name(), s.kind() == RuleStage.Kind.FEE ? s.pricePerHour() : null)).toList();
        return new PricePlan.Rule(
                r.id().toString(),
                r.isSiteRule() ? "SITE" : "ZONE",
                r.priority(),
                r.weekdays().stream().sorted().toList(),
                r.dayTypes() == null ? null : r.dayTypes().stream().map(Enum::name).sorted().toList(),
                r.appliesHolidays(),
                r.start().toString(),
                r.end().toString(),
                r.limitFrom().name(),
                stages,
                r.maxMinutes(),
                r.dailyCap());
    }
}
