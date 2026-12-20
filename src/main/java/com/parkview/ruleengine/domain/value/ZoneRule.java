package com.parkview.ruleengine.domain.value;

import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One operator-defined rule of a zone, or of a site ({@code zone_rules}, edited in the operator UI). A site rule has no zone
 * and applies in the whole site, inside its zones too; at equal priority a zone rule is evaluated before a site rule.
 *
 * @param zoneId          the zone of a zone rule, null for a site rule
 * @param priority        lower number is evaluated first
 * @param vehicleTypes    codes {@code car|mc|truck|bus|ev}; empty means all vehicles
 * @param permitRequired  {@code resident|disabled|ev|loading} or null
 * @param weekdays        ISO weekdays 1 (Monday) to 7 (Sunday) on which a window starts
 * @param start           window start (inclusive)
 * @param end             window end (exclusive); before {@code start} the window crosses midnight
 * @param appliesHolidays whether the rule also applies on public holidays
 * @param maxMinutes      stay limit overriding the zone default, null when the rule defines none
 * @param noParking       parking is forbidden while the rule applies
 * @param dayTypes        the kinds of day the rule applies on (ADR 0044), null for a legacy rule, which uses {@code weekdays} and
 *                        {@code appliesHolidays} alone. When set, {@code appliesHolidays} is ignored and a day must be of one of the types
 *                        <em>and</em> have its weekday in {@code weekdays}
 * @param stages          the stages of a stay (free, disc, fee, over), null for a legacy rule. When set, the rule decides the stay limit
 *                        category and its limit is derived from the stages ({@link RuleStage#derivedLimit}), whatever {@code maxMinutes} says
 * @param limitFrom       from when the limit counts, never null ({@link LimitFrom#ARRIVAL} when the column is empty)
 * @param dailyCap        the most a day can cost, carried but not used yet
 */
public record ZoneRule(
        UUID id,
        String zoneId,
        String label,
        int priority,
        List<String> vehicleTypes,
        String permitRequired,
        Set<Integer> weekdays,
        LocalTime start,
        LocalTime end,
        boolean appliesHolidays,
        Integer maxMinutes,
        boolean noParking,
        Set<DayType> dayTypes,
        List<RuleStage> stages,
        LimitFrom limitFrom,
        BigDecimal dailyCap
) {

    /** An empty list of day types or of stages is the same as none (a legacy rule); a missing {@code limitFrom} is {@link LimitFrom#ARRIVAL}. */
    public ZoneRule {
        dayTypes = dayTypes == null || dayTypes.isEmpty() ? null : Set.copyOf(dayTypes);
        stages = stages == null || stages.isEmpty() ? null : List.copyOf(stages);
        limitFrom = limitFrom == null ? LimitFrom.ARRIVAL : limitFrom;
    }

    /** A rule without day types and stages (a legacy rule). */
    public ZoneRule(UUID id, String zoneId, String label, int priority, List<String> vehicleTypes, String permitRequired,
                    Set<Integer> weekdays, LocalTime start, LocalTime end, boolean appliesHolidays, Integer maxMinutes, boolean noParking) {
        this(id, zoneId, label, priority, vehicleTypes, permitRequired, weekdays, start, end, appliesHolidays, maxMinutes, noParking,
                null, null, null, null);
    }

    /**
     * Stay limit in minutes, zero when the rule defines none (a limit of zero or less is not a limit). With stages it is the limit the stages
     * derive (zero without a final OVER stage), not the {@code maxMinutes} column.
     */
    public int definedMaxMinutes() {
        if (stages != null) {
            Integer derived = RuleStage.derivedLimit(stages);
            return derived == null ? 0 : Math.max(derived, 0);
        }
        return maxMinutes == null ? 0 : Math.max(maxMinutes, 0);
    }

    public boolean definesPermit() {
        return permitRequired != null && !permitRequired.isBlank();
    }

    /**
     * Whether the rule decides the stay limit category. A rule with stages always does, also without a limit: that is an explicit "no limit"
     * which lifts the limit of a wider rule. A legacy rule decides it only with a limit above zero.
     */
    public boolean definesMaxMinutes() {
        return stages != null || definedMaxMinutes() > 0;
    }

    /** A rule of the site (no zone), as opposed to a rule of a zone. */
    public boolean isSiteRule() {
        return zoneId == null;
    }
}
