package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;
import org.junit.jupiter.params.provider.Arguments;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Loads {@code rule-cases.json}, the contract table of parkview-e2e (ADR 0044) that rule-service and mapping-service are both tested against,
 * and builds the domain objects the cases describe. The file is a copy and must stay identical to {@code contracts/rule-cases.json} there.
 */
final class RuleCases {

    static final JsonNode ROOT = load();
    static final ZoneId ZONE = ZoneId.of(ROOT.get("zone").asString());
    static final String COUNTRY = ROOT.get("country").asString();
    static final Set<LocalDate> HOLIDAYS = holidays();
    static final Predicate<LocalDate> IS_HOLIDAY = HOLIDAYS::contains;

    private RuleCases() {
    }

    private static JsonNode load() {
        try (InputStream in = RuleCases.class.getResourceAsStream("/rule-cases.json")) {
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Set<LocalDate> holidays() {
        Set<LocalDate> days = new HashSet<>();
        ROOT.get("holidays").forEach(d -> days.add(LocalDate.parse(d.asString())));
        return days;
    }

    /** The cases of a section as (name, case) arguments; a case without a name is named by its note or date. */
    static Stream<Arguments> section(String name) {
        List<Arguments> cases = new ArrayList<>();
        for (JsonNode c : ROOT.get(name)) {
            String label = c.has("name") ? c.get("name").asString() : c.has("note") ? c.get("note").asString() : c.get("date").asString();
            cases.add(Arguments.of(label, c));
        }
        return cases.stream();
    }

    static ZonedDateTime at(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(ZONE);
    }

    static ZoneRule rule(JsonNode n) {
        String level = text(n, "level");
        Set<Integer> weekdays = new HashSet<>(Set.of(1, 2, 3, 4, 5, 6, 7));
        if (n.has("weekdays")) {
            weekdays.clear();
            n.get("weekdays").forEach(d -> weekdays.add(d.intValue()));
        }
        Set<DayType> dayTypes = null;
        if (n.has("dayTypes") && !n.get("dayTypes").isNull()) {
            dayTypes = new HashSet<>();
            for (JsonNode d : n.get("dayTypes")) {
                dayTypes.add(DayType.valueOf(d.asString()));
            }
        }
        List<RuleStage> stages = null;
        if (n.has("stages") && !n.get("stages").isNull()) {
            stages = stages(n.get("stages"));
        }
        return new ZoneRule(
                UUID.nameUUIDFromBytes(text(n, "id", "rule").getBytes()),
                "SITE".equals(level) ? null : "zone-1",
                "rule",
                n.has("priority") ? n.get("priority").intValue() : 100,
                List.of(), null, weekdays,
                LocalTime.parse(text(n, "startTime", "00:00")),
                LocalTime.parse(text(n, "endTime", "00:00")),
                !n.has("appliesHolidays") || n.get("appliesHolidays").booleanValue(),
                n.has("maxMinutes") && !n.get("maxMinutes").isNull() ? n.get("maxMinutes").intValue() : null,
                false, dayTypes, stages, LimitFrom.parse(text(n, "limitFrom", "ARRIVAL")), null);
    }

    static List<RuleStage> stages(JsonNode array) {
        List<RuleStage> stages = new ArrayList<>();
        for (JsonNode s : array) {
            stages.add(new RuleStage(
                    s.has("minutes") && !s.get("minutes").isNull() ? s.get("minutes").intValue() : null,
                    RuleStage.Kind.valueOf(s.get("kind").asString()),
                    s.has("pricePerHour") ? BigDecimal.valueOf(s.get("pricePerHour").asDouble()) : null));
        }
        return stages;
    }

    /** The name of the id the case gave the rule, so the test can say which rule decided. */
    static UUID idOf(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    private static String text(JsonNode n, String field) {
        return text(n, field, null);
    }

    private static String text(JsonNode n, String field, String fallback) {
        return n.has(field) && !n.get(field).isNull() ? n.get(field).asString() : fallback;
    }
}
