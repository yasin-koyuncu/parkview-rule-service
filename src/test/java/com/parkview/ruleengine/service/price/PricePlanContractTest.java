package com.parkview.ruleengine.service.price;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneRule;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the {@code planCases} of {@code stage-price-cases.json}, the table of parkview-e2e (ADR 0045) that session-service
 * prices its {@code priceCases} from. The file is a copy and must stay identical to {@code contracts/stage-price-cases.json} there.
 */
class PricePlanContractTest {

    private static final JsonNode ROOT = load();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode load() {
        try (InputStream in = PricePlanContractTest.class.getResourceAsStream("/stage-price-cases.json")) {
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Stream<JsonNode> planCases() {
        List<JsonNode> cases = new ArrayList<>();
        ROOT.get("planCases").forEach(cases::add);
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("planCases")
    void buildsThePlanOfThePlace(JsonNode c) {
        JsonNode site = c.get("site");
        String zoneId = c.get("zoneId").isNull() ? null : c.get("zoneId").asString();
        List<ZoneRule> rules = new ArrayList<>();
        // a rule that is switched off is never read: the repository returns enabled rules only
        c.get("rules").forEach(r -> {
            if (r.get("enabled").booleanValue()) {
                rules.add(rule(r));
            }
        });
        LocalDate from = LocalDateTime.parse(c.get("start").asString()).toLocalDate();

        PricePlan plan = PricePlanBuilder.build(Place.of("site-1", zoneId), site.get("currency").asString(), site.get("timezone").asString(),
                rules, day -> false, day -> DayType.WEEKDAY, from);

        assertThat(plan.version()).isEqualTo(1);
        assertThat(plan.currency()).isEqualTo("SEK");
        assertThat(plan.unitSeconds()).isEqualTo(60);
        assertThat(plan.pricedByStages()).isEqualTo(c.get("expectedPricedByStages").asBoolean());
        JsonNode expected = c.get("expectedRules");
        JsonNode actual = JSON.valueToTree(plan.rules());
        assertThat(actual.size()).as("number of rules").isEqualTo(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            assertRule(expected.get(i), actual.get(i));
        }
    }

    /** The id of an expected rule is the name the case gave it; the rule built from it has the name-based UUID. */
    private static void assertRule(JsonNode expected, JsonNode actual) {
        assertThat(actual.get("id").asString()).isEqualTo(UUID.nameUUIDFromBytes(expected.get("id").asString().getBytes()).toString());
        for (String field : List.of("level", "priority", "weekdays", "dayTypes", "appliesHolidays", "startTime", "endTime", "limitFrom", "maxMinutes", "dailyCap")) {
            assertThat(norm(actual.get(field))).as(field + " of " + expected.get("id").asString()).isEqualTo(norm(expected.get(field)));
        }
        JsonNode es = expected.get("stages");
        JsonNode as = actual.get("stages");
        if (es == null || es.isNull()) {
            assertThat(as == null || as.isNull()).as("stages").isTrue();
            return;
        }
        assertThat(as.size()).isEqualTo(es.size());
        for (int i = 0; i < es.size(); i++) {
            for (String f : List.of("minutes", "kind", "pricePerHour")) {
                assertThat(norm(as.get(i).get(f))).as("stage " + i + " " + f).isEqualTo(norm(es.get(i).get(f)));
            }
        }
    }

    /** A number as a BigDecimal without trailing zeros, null for absent or null, anything else as text, an array as its normalised items. */
    private static Object norm(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isNumber()) {
            return n.decimalValue().stripTrailingZeros();
        }
        if (n.isArray()) {
            List<Object> items = new ArrayList<>();
            n.forEach(i -> items.add(norm(i)));
            return items;
        }
        return n.asString();
    }

    @Test
    void aSiteWithoutACurrencyGetsAnEmptyPlan() {
        ZoneRule rule = new ZoneRule(UUID.randomUUID(), null, "r", 100, List.of(), null, Set.of(1, 2, 3, 4, 5, 6, 7), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT,
                true, null, false, null, List.of(new RuleStage(null, RuleStage.Kind.FEE, new BigDecimal("10"))), LimitFrom.ARRIVAL, null);

        PricePlan plan = PricePlanBuilder.build(Place.of("site-1", null), "  ", "Europe/Stockholm", List.of(rule), d -> false, d -> DayType.WEEKDAY, LocalDate.of(2026, 12, 11));

        assertThat(plan.rules()).isEmpty();
        assertThat(plan.pricedByStages()).isFalse();
        assertThat(plan.currency()).isNull();
    }

    @Test
    void rulesAtEqualPriorityAreJudgedZoneFirstThenById() {
        List<RuleStage> fee = List.of(new RuleStage(null, RuleStage.Kind.FEE, new BigDecimal("10")));
        UUID low = new UUID(0, 1);
        UUID high = new UUID(0, 2);
        ZoneRule site = new ZoneRule(low, null, "site", 100, List.of(), null, Set.of(1), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, true, null, false, null, fee, null, null);
        ZoneRule zoneB = new ZoneRule(high, "z1", "zoneB", 100, List.of(), null, Set.of(1), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, true, null, false, null, fee, null, null);
        ZoneRule zoneA = new ZoneRule(low, "z1", "zoneA", 100, List.of(), null, Set.of(1), LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, true, null, false, null, fee, null, null);

        PricePlan plan = PricePlanBuilder.build(Place.of("site-1", "z1"), "SEK", "Europe/Stockholm", List.of(site, zoneB, zoneA), d -> false, d -> DayType.WEEKDAY, LocalDate.of(2026, 12, 11));

        assertThat(plan.rules()).extracting(PricePlan.Rule::level, PricePlan.Rule::id)
                .containsExactly(Tuple.tuple("ZONE", low.toString()), Tuple.tuple("ZONE", high.toString()),
                        Tuple.tuple("SITE", low.toString()));
    }

    // ---- the input rules of a case, as the mapping-service view publishes them

    private static ZoneRule rule(JsonNode n) {
        Set<Integer> weekdays = new HashSet<>();
        n.get("weekdays").forEach(d -> weekdays.add(d.intValue()));
        Set<DayType> dayTypes = null;
        if (!n.get("dayTypes").isNull()) {
            dayTypes = new HashSet<>();
            for (JsonNode d : n.get("dayTypes")) {
                dayTypes.add(DayType.valueOf(d.asString()));
            }
        }
        List<RuleStage> stages = null;
        if (!n.get("stages").isNull()) {
            stages = new ArrayList<>();
            for (JsonNode s : n.get("stages")) {
                stages.add(new RuleStage(
                        s.get("minutes").isNull() ? null : s.get("minutes").intValue(),
                        RuleStage.Kind.valueOf(s.get("kind").asString()),
                        s.has("pricePerHour") ? s.get("pricePerHour").decimalValue() : null));
            }
        }
        List<String> vehicleTypes = new ArrayList<>();
        n.get("vehicleTypes").forEach(v -> vehicleTypes.add(v.asString()));
        return new ZoneRule(
                UUID.nameUUIDFromBytes(n.get("id").asString().getBytes()),
                n.get("zoneId").isNull() ? null : n.get("zoneId").asString(),
                n.get("id").asString(),
                n.get("priority").intValue(),
                vehicleTypes,
                n.get("permitRequired").isNull() ? null : n.get("permitRequired").asString(),
                weekdays,
                LocalTime.parse(n.get("startTime").asString()),
                LocalTime.parse(n.get("endTime").asString()),
                n.get("appliesHolidays").booleanValue(),
                n.get("maxMinutes").isNull() ? null : n.get("maxMinutes").intValue(),
                n.get("noParking").booleanValue(),
                dayTypes, stages, LimitFrom.parse(n.get("limitFrom").asString()),
                n.get("dailyCap").isNull() ? null : n.get("dailyCap").decimalValue(),
                date(n, "validFrom"), date(n, "validTo"), seasonDay(n, "seasonFrom"), seasonDay(n, "seasonTo"));
    }

    /** A validity date of a case, absent or null = no limit (ADR 0047). */
    private static LocalDate date(JsonNode n, String field) {
        return n.has(field) && !n.get(field).isNull() ? LocalDate.parse(n.get(field).asString()) : null;
    }

    /** A season day ({@code MM-DD}) of a case, absent or null = no season. */
    private static MonthDay seasonDay(JsonNode n, String field) {
        return n.has(field) && !n.get(field).isNull() ? MonthDay.parse("--" + n.get(field).asString()) : null;
    }
}
