package com.parkview.ruleengine.domain.value;

import com.parkview.ruleengine.domain.type.LimitFrom;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * A zone rule or site rule as it was when it decided a violation (review F17): frozen onto the violation and into the evidence of the fine as
 * structured data, next to the plain-language {@code ruleSummary}. The text says what applied; this says which rule it was, so a disputed
 * fine can be traced to the rule in mapping-service ({@code ruleId} in its rule history, at the time of issue), even if the rule has been
 * changed or deleted since. It is a copy: nothing in it changes when the rule does. Times are {@code HH:mm} text, so the stored form has no
 * dependency on a date-time module.
 *
 * @param role       what the rule decided: {@code no_parking}, {@code permit} or {@code max_minutes}
 * @param scope      {@code zone} for a rule of a zone, {@code site} for a rule of the whole site
 * @param zoneId     the zone of a zone rule, null for a site rule
 * @param weekdays   ISO weekdays, 1 Monday to 7 Sunday, sorted
 * @param startTime  {@code HH:mm}, inclusive
 * @param endTime    {@code HH:mm}, exclusive; before the start the window crosses midnight, equal to it means the whole day
 * @param dayTypes   {@code WEEKDAY}, {@code DAY_BEFORE_HOLIDAY}, {@code HOLIDAY} (sorted) when the rule has day types (ADR 0044), else null;
 *                   {@code appliesHolidays} did not count then
 * @param stages     the stages of the rule, null for a legacy rule; {@code maxMinutes} is then the limit they derive
 * @param limitFrom  {@code ARRIVAL} or {@code WINDOW_START}: from when the limit counted
 * @param dailyCap   the most a day can cost, null when none (not used yet)
 * @param validFrom  {@code yyyy-MM-dd}, the first local date the rule was in force (ADR 0047), null when it had no start date
 * @param validTo    {@code yyyy-MM-dd}, the last local date the rule was in force, null when it had no end date
 * @param seasonFrom {@code MM-DD}, the first day of the yearly season the rule was limited to, null when it had none
 * @param seasonTo   {@code MM-DD}, the last day of the season (before {@code seasonFrom} when the season wraps over New Year)
 */
@Schema(description = "A rule as it was when it decided the violation; a copy, not a reference")
public record AppliedRule(
        @Schema(description = "The id the rule has in mapping-service; look it up in the rule history of the site (it may be deleted now)") UUID ruleId,
        @Schema(allowableValues = {"no_parking", "permit", "max_minutes"}) String role,
        @Schema(allowableValues = {"zone", "site"}) String scope,
        String zoneId,
        String label,
        int priority,
        List<String> vehicleTypes,
        String permitRequired,
        List<Integer> weekdays,
        @Schema(example = "08:00") String startTime,
        @Schema(example = "18:00") String endTime,
        boolean appliesHolidays,
        Integer maxMinutes,
        boolean noParking,
        List<String> dayTypes,
        List<RuleStage> stages,
        @Schema(allowableValues = {"ARRIVAL", "WINDOW_START"}) String limitFrom,
        BigDecimal dailyCap,
        @Schema(example = "2026-12-28", description = "First local date the rule was in force; null when it had no start date") String validFrom,
        @Schema(example = "2027-03-31", description = "Last local date the rule was in force; null when it had no end date") String validTo,
        @Schema(example = "11-01", description = "First day of the yearly season the rule was limited to; null when it had none") String seasonFrom,
        @Schema(example = "03-31", description = "Last day of the season; before the first day when the season wraps over New Year") String seasonTo) {

    /** A rule without validity dates and season, as it was frozen before ADR 0047. */
    public AppliedRule(UUID ruleId, String role, String scope, String zoneId, String label, int priority, List<String> vehicleTypes,
                       String permitRequired, List<Integer> weekdays, String startTime, String endTime, boolean appliesHolidays,
                       Integer maxMinutes, boolean noParking, List<String> dayTypes, List<RuleStage> stages, String limitFrom, BigDecimal dailyCap) {
        this(ruleId, role, scope, zoneId, label, priority, vehicleTypes, permitRequired, weekdays, startTime, endTime, appliesHolidays,
                maxMinutes, noParking, dayTypes, stages, limitFrom, dailyCap, null, null, null, null);
    }

    /** A rule without day types and stages, as it was frozen before ADR 0044. */
    public AppliedRule(UUID ruleId, String role, String scope, String zoneId, String label, int priority, List<String> vehicleTypes,
                       String permitRequired, List<Integer> weekdays, String startTime, String endTime, boolean appliesHolidays,
                       Integer maxMinutes, boolean noParking) {
        this(ruleId, role, scope, zoneId, label, priority, vehicleTypes, permitRequired, weekdays, startTime, endTime, appliesHolidays,
                maxMinutes, noParking, null, null, null, null);
    }

    public static final String NO_PARKING = "no_parking";
    public static final String PERMIT = "permit";
    public static final String MAX_MINUTES = "max_minutes";

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    public static AppliedRule of(ZoneRule rule, String role) {
        return new AppliedRule(rule.id(), role, rule.isSiteRule() ? "site" : "zone", rule.zoneId(), rule.label(), rule.priority(),
                List.copyOf(rule.vehicleTypes()), rule.permitRequired(), rule.weekdays().stream().sorted().toList(),
                time(rule.start()), time(rule.end()), rule.appliesHolidays(), maxMinutes(rule), rule.noParking(),
                rule.dayTypes() == null ? null : rule.dayTypes().stream().map(Enum::name).sorted().toList(), rule.stages(),
                limitFrom(rule), rule.dailyCap(),
                rule.validFrom() == null ? null : rule.validFrom().toString(), rule.validTo() == null ? null : rule.validTo().toString(),
                season(rule.seasonFrom()), season(rule.seasonTo()));
    }

    /** {@code MM-DD}; null for a rule without a season, so the frozen form of a rule without dates does not change. */
    private static String season(MonthDay day) {
        return day == null ? null : String.format("%02d-%02d", day.getMonthValue(), day.getDayOfMonth());
    }

    /** Null for a rule as it was before ADR 0044 (no day types, no stages, counted from arrival), so its frozen form does not change. */
    private static String limitFrom(ZoneRule rule) {
        boolean plain = rule.dayTypes() == null && rule.stages() == null && rule.limitFrom() == LimitFrom.ARRIVAL;
        return plain ? null : rule.limitFrom().name();
    }

    /** The limit the stages derive when the rule has stages, else the column. */
    private static Integer maxMinutes(ZoneRule rule) {
        return rule.stages() == null ? rule.maxMinutes() : RuleStage.derivedLimit(rule.stages());
    }

    private static String time(LocalTime value) {
        return value.format(HH_MM);
    }
}
