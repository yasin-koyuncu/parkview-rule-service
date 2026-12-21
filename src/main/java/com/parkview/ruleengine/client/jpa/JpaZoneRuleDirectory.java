package com.parkview.ruleengine.client.jpa;

import com.parkview.ruleengine.client.ZoneRuleDirectory;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.readmodel.ZoneRuleView;
import com.parkview.ruleengine.readmodel.ZoneRuleViewRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Reads the enabled rules of a zone or of a site. Rules that cannot be evaluated (no window, unreadable day types or stages, an unreadable validity
 * date or season, a season with only one side) are skipped with a warning: a rule we cannot read must not be read as a legacy rule that applies on
 * other days than it was written for, nor as a rule that is in force every day.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class JpaZoneRuleDirectory implements ZoneRuleDirectory {

    private static final TypeReference<List<RuleStage>> STAGES = new TypeReference<>() {
    };
    /** {@code MM-DD}; the database check is the same, and it refuses 29 February so a season is the same every year. */
    private static final Pattern SEASON_DAY = Pattern.compile("\\d{2}-\\d{2}");

    private final ZoneRuleViewRepository rules;
    private final ObjectMapper objectMapper;

    @Override
    public List<ZoneRule> enabledRulesOf(String zoneId) {
        return toRules(rules.findByZoneIdAndEnabledTrue(zoneId));
    }

    @Override
    public List<ZoneRule> enabledSiteRulesOf(String siteId) {
        return toRules(rules.findBySiteIdAndZoneIdIsNullAndEnabledTrue(siteId));
    }

    private List<ZoneRule> toRules(List<ZoneRuleView> views) {
        return views.stream()
                .map(this::toRule)
                .filter(Objects::nonNull)
                .toList();
    }

    /** @return the rule, or null (skipped) when its time window is missing or unreadable */
    private ZoneRule toRule(ZoneRuleView view) {
        LocalTime start = parseTime(view.getStartTime());
        LocalTime end = parseTime(view.getEndTime());
        if (start == null || end == null) {
            log.warn("Skipping rule {} of site {} zone {}: no usable time window", view.getId(), view.getSiteId(), view.getZoneId());
            return null;
        }
        Set<DayType> dayTypes;
        List<RuleStage> stages;
        try {
            dayTypes = dayTypes(view.getDayTypes());
            stages = stages(view.getStages());
        } catch (IllegalArgumentException | JacksonException e) {
            log.warn("Skipping rule {} of site {} zone {}: unreadable day types or stages ({})", view.getId(), view.getSiteId(), view.getZoneId(),
                    e.getMessage());
            return null;
        }
        LocalDate validFrom;
        LocalDate validTo;
        MonthDay seasonFrom;
        MonthDay seasonTo;
        try {
            validFrom = date(view.getValidFrom());
            validTo = date(view.getValidTo());
            seasonFrom = seasonDay(view.getSeasonFrom());
            seasonTo = seasonDay(view.getSeasonTo());
        } catch (DateTimeException e) {
            log.warn("Skipping rule {} of site {} zone {}: unreadable validity date or season ({})", view.getId(), view.getSiteId(), view.getZoneId(),
                    e.getMessage());
            return null;
        }
        if ((seasonFrom == null) != (seasonTo == null)) {
            log.warn("Skipping rule {} of site {} zone {}: a season with only one side", view.getId(), view.getSiteId(), view.getZoneId());
            return null;
        }
        return new ZoneRule(view.getId(), view.getZoneId(), view.getLabel(), view.getPriority(),
                codes(view.getVehicleTypes()), view.getPermitRequired(), weekdays(view.getWeekdays()),
                start, end, view.isAppliesHolidays(), view.getMaxMinutes(), view.isNoParking(),
                dayTypes, stages, LimitFrom.parse(view.getLimitFrom()), view.getDailyCap(), validFrom, validTo, seasonFrom, seasonTo);
    }

    /** Null for a null or blank column; {@code yyyy-MM-dd} otherwise, anything else is an error (the rule is skipped). */
    private static LocalDate date(String value) {
        return value == null || value.isBlank() ? null : LocalDate.parse(value.trim());
    }

    /** Null for a null or blank column; {@code MM-DD} of a day that exists in every year otherwise, anything else (also 02-29) is an error. */
    private static MonthDay seasonDay(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        if (!SEASON_DAY.matcher(text).matches()) {
            throw new DateTimeException("not MM-DD: " + text);
        }
        int month = Integer.parseInt(text.substring(0, 2));
        int day = Integer.parseInt(text.substring(3));
        if (month == 2 && day == 29) {
            throw new DateTimeException("29 February is not a season day");
        }
        return MonthDay.of(month, day);
    }

    /** Null (a legacy rule) for a null or empty column; an unknown name is an error. */
    private static Set<DayType> dayTypes(String[] values) {
        if (values == null || values.length == 0) {
            return null;
        }
        EnumSet<DayType> types = EnumSet.noneOf(DayType.class);
        for (String value : values) {
            types.add(DayType.valueOf(value.trim().toUpperCase(Locale.ROOT)));
        }
        return types;
    }

    private List<RuleStage> stages(String json) {
        return json == null || json.isBlank() ? null : objectMapper.readValue(json, STAGES);
    }

    private static LocalTime parseTime(String value) {
        try {
            return value == null ? null : LocalTime.parse(value.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static List<String> codes(String[] vehicleTypes) {
        if (vehicleTypes == null) {
            return List.of();
        }
        return Arrays.stream(vehicleTypes)
                .filter(Objects::nonNull)
                .map(code -> code.trim().toLowerCase(Locale.ROOT))
                .filter(code -> !code.isEmpty())
                .toList();
    }

    private static Set<Integer> weekdays(Integer[] weekdays) {
        return weekdays == null ? Set.of() : Arrays.stream(weekdays).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }
}
