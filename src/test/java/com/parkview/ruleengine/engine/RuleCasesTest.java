package com.parkview.ruleengine.engine;

import com.parkview.platform.domain.Place;
import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.client.ActiveSessionDirectory;
import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.config.RuleEngineProperties;
import com.parkview.ruleengine.country.CountryRulesRegistry;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.country.GenericRules;
import com.parkview.ruleengine.country.SwedishRules;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.domain.value.RuleStage;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.geometry.Point;
import com.parkview.ruleengine.geometry.Polygon;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs every section of the shared contract table {@code rule-cases.json} (ADR 0044) against the engine. */
class RuleCasesTest {

    private static final String PLATE = "ABC123";
    private static final String ZONE_ID = "zone-1";

    private final SwedishRules sweden = new SwedishRules();
    private final HolidayCalendar holidays = mock(HolidayCalendar.class);
    private final PermitDirectory permits = mock(PermitDirectory.class);
    private final ActiveSessionDirectory sessions = mock(ActiveSessionDirectory.class);
    private final VehicleDirectory vehicles = mock(VehicleDirectory.class);
    private final RuleSource ruleSource = mock(RuleSource.class);
    private RuleResolver resolver;
    private ViolationEvaluator evaluator;

    @BeforeEach
    void setUp() {
        when(holidays.isHoliday(anyString(), any(LocalDate.class))).thenAnswer(call -> RuleCases.IS_HOLIDAY.test(call.getArgument(1)));
        when(vehicles.lookup(anyString(), anyString())).thenReturn(Optional.empty());
        GenericRules generic = new GenericRules();
        var countries = new CountryRulesRegistry(List.of(sweden, generic), generic);
        var metrics = new EngineMetrics(new SimpleMeterRegistry());
        var properties = new RuleEngineProperties(0.85, 0.90, 0.5, 10, 30, 5, 5, 10,
                java.util.Map.of(), 60000, 20, 15, 120, 60000, 10, 5, 15, 600, 6, 60, false, java.time.Duration.ofMinutes(15), 90);
        resolver = new RuleResolver(holidays, metrics, countries);
        evaluator = new ViolationEvaluator(ruleSource, resolver, permits, sessions, vehicles, properties, metrics);
    }

    static Stream<Arguments> dayTypeCases() {
        return RuleCases.section("dayTypeCases");
    }

    static Stream<Arguments> windowCases() {
        return RuleCases.section("windowCases");
    }

    static Stream<Arguments> stageCases() {
        return RuleCases.section("stageCases");
    }

    static Stream<Arguments> overstayCases() {
        return RuleCases.section("overstayCases");
    }

    static Stream<Arguments> resolveCases() {
        return RuleCases.section("resolveCases");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dayTypeCases")
    void dayTypeOfADate(String name, JsonNode c) {
        LocalDate date = LocalDate.parse(c.get("date").asString());

        assertThat(sweden.dayTypeOf(date, RuleCases.IS_HOLIDAY)).isEqualTo(DayType.valueOf(c.get("expected").asString()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("windowCases")
    void aRuleAppliesAtAnInstant(String name, JsonNode c) {
        ZoneRule rule = RuleCases.rule(c.get("rule"));
        ZonedDateTime at = RuleCases.at(c.get("at").asString());

        boolean applies = RuleSchedule.applies(rule, at, RuleCases.IS_HOLIDAY, date -> sweden.dayTypeOf(date, RuleCases.IS_HOLIDAY));

        assertThat(applies).isEqualTo(c.get("applies").booleanValue());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stageCases")
    void theLimitAndDecisionOfAStageList(String name, JsonNode c) {
        if (!c.get("valid").booleanValue()) {
            return; // validation of stages is mapping-service's job
        }
        JsonNode stages = c.get("stages");
        List<RuleStage> list = stages.isNull() ? null : RuleCases.stages(stages);
        ZoneRule rule = RuleCases.rule(rule(stages));

        Integer expectedLimit = c.get("limitMinutes").isNull() ? null : c.get("limitMinutes").intValue();
        assertThat(RuleStage.derivedLimit(list)).isEqualTo(expectedLimit);
        assertThat(rule.definedMaxMinutes()).isEqualTo(expectedLimit == null ? 0 : expectedLimit);
        assertThat(rule.definesMaxMinutes()).isEqualTo(c.get("decidesStay").booleanValue());
    }

    /** A rule node that has only the given stages (null: a legacy rule without a limit). */
    private static JsonNode rule(JsonNode stages) {
        var node = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
        node.set("stages", stages);
        return node;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("overstayCases")
    void anOverstayIsDecidedByTheLimitAndWhereItCountsFrom(String name, JsonNode c) {
        ZoneRule rule = RuleCases.rule(c.get("rule"));
        Instant arrived = RuleCases.at(c.get("arrived").asString()).toInstant();
        Instant observed = RuleCases.at(c.get("observed").asString()).toInstant();
        Place place = Place.of(ZONE_ID, ZONE_ID);
        when(ruleSource.rulesOf(place)).thenReturn(List.of(rule));
        when(sessions.startOfActiveSession(anyString(), anyString(), any(Place.class))).thenReturn(Optional.of(arrived));
        Polygon square = new Polygon(List.of(new Point(0, 0), new Point(10, 0), new Point(10, 10), new Point(0, 10)));
        ParkingSpot spot = new ParkingSpot(UUID.randomUUID(), ZONE_ID, ZONE_ID, "A1", "paid", null, square, 0, 0, 0);
        ZoneInfo zone = new ZoneInfo("Storgatan 1", 0, RuleCases.COUNTRY, RuleCases.ZONE);

        Optional<ViolationType> type = evaluator.evaluate(
                new Observation(zone, spot, true, PLATE, Plates.DEFAULT_COUNTRY, null, observed));

        assertThat(type.filter(t -> t == ViolationType.OVERSTAY).isPresent()).isEqualTo(c.get("overstay").booleanValue());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("resolveCases")
    void theResolverPicksTheDecidingRule(String name, JsonNode c) {
        List<ZoneRule> rules = new ArrayList<>();
        c.get("rules").forEach(r -> rules.add(RuleCases.rule(r)));
        Instant at = RuleCases.at(c.get("at").asString()).toInstant();
        ZoneInfo zone = new ZoneInfo(null, 0, RuleCases.COUNTRY, RuleCases.ZONE);
        var vehicle = new VehicleContext(PLATE, null, Plates.DEFAULT_COUNTRY, vehicles, false);

        RuleOutcome outcome = resolver.resolve(rules, zone, at, vehicle);

        int expected = c.get("expectedLimitMinutes").isNull() ? 0 : c.get("expectedLimitMinutes").intValue();
        assertThat(outcome.maxMinutes()).isEqualTo(expected);
        assertThat(outcome.maxMinutesDecided()).isTrue();
        assertThat(outcome.maxMinutesRule().id()).isEqualTo(RuleCases.idOf(c.get("decidedBy").asString()));
    }
}
