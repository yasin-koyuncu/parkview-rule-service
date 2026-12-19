package com.parkview.ruleengine.domain.value;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalTime;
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
        boolean noParking) {

    public static final String NO_PARKING = "no_parking";
    public static final String PERMIT = "permit";
    public static final String MAX_MINUTES = "max_minutes";

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    public static AppliedRule of(ZoneRule rule, String role) {
        return new AppliedRule(rule.id(), role, rule.isSiteRule() ? "site" : "zone", rule.zoneId(), rule.label(), rule.priority(),
                List.copyOf(rule.vehicleTypes()), rule.permitRequired(), rule.weekdays().stream().sorted().toList(),
                time(rule.start()), time(rule.end()), rule.appliesHolidays(), rule.maxMinutes(), rule.noParking());
    }

    private static String time(LocalTime value) {
        return value.format(HH_MM);
    }
}
