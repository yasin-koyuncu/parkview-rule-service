package com.parkview.ruleengine.engine;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.ActiveSessionDirectory;
import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.config.RuleEngineProperties;
import com.parkview.ruleengine.domain.value.AppliedRule;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.domain.type.VehicleClass;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.geometry.Point;
import com.parkview.ruleengine.geometry.Polygon;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The plain-language rule text that is frozen into the evidence of a fine: which rule decided, in words, from the rule that was evaluated. */
class RuleSummariesTest {

    // Monday 2026-10-12 10:00 Stockholm
    private static final Instant NOW = Instant.parse("2026-10-12T08:00:00Z");
    private static final String ZONE_ID = "zone-1";
    private static final String PLATE = "ABC123";

    private final RuleSource ruleCache = mock(RuleSource.class);
    private final PermitDirectory permits = mock(PermitDirectory.class);
    private final ActiveSessionDirectory sessions = mock(ActiveSessionDirectory.class);
    private final VehicleDirectory vehicles = mock(VehicleDirectory.class);
    private final HolidayCalendar holidays = mock(HolidayCalendar.class);
    private ViolationEvaluator evaluator;

    @BeforeEach
    void setUp() {
        EngineMetrics metrics = new EngineMetrics(new SimpleMeterRegistry());
        RuleEngineProperties properties = new RuleEngineProperties(0.85, 0.90, 0.5, 10, 30, 5, 5, 10,
                java.util.Map.of(), 60000, 20, 15, 120, 60000, 10, 5, 15, 600, 6, 60, true, java.time.Duration.ofMinutes(15), 90);
        evaluator = new ViolationEvaluator(ruleCache, new RuleResolver(holidays, metrics, new com.parkview.ruleengine.country.CountryRulesRegistry(java.util.List.of(new com.parkview.ruleengine.country.SwedishRules()), new com.parkview.ruleengine.country.GenericRules())), permits, sessions, vehicles, properties, metrics);
        when(ruleCache.rulesOf(Place.of(ZONE_ID, ZONE_ID))).thenReturn(List.of());
        when(vehicles.lookup(anyString(), anyString())).thenReturn(Optional.empty());
        when(sessions.startOfActiveSession(anyString(), anyString(), any(Place.class))).thenReturn(Optional.empty());
        when(permits.holdsAll(anyString(), anyString(), any(Place.class), any(), any(), any())).thenReturn(true);
    }

    private static ParkingSpot spot(String type, String permitType, int maxMinutes) {
        Polygon square = new Polygon(List.of(new Point(0, 0), new Point(10, 0), new Point(10, 10), new Point(0, 10)));
        return new ParkingSpot(UUID.randomUUID(), ZONE_ID, ZONE_ID, "A1", type, permitType, square, 0, 0, maxMinutes);
    }

    private Finding assess(ParkingSpot spot, boolean insideLines, int zoneMax, ZoneRule... rules) {
        when(ruleCache.rulesOf(Place.of(ZONE_ID, ZONE_ID))).thenReturn(List.of(rules));
        ZoneInfo zone = new ZoneInfo("Storgatan 1", zoneMax, "SE", ZoneInfo.DEFAULT_TIMEZONE);
        return evaluator.assess(new Observation(zone, spot, insideLines, PLATE, "SE", VehicleClass.CAR, NOW)).orElseThrow();
    }

    @Test
    void assessAndEvaluateAgree() {
        ParkingSpot noParking = spot("no_parking", null, 0);
        ZoneInfo zone = new ZoneInfo("Storgatan 1", 0, "SE", ZoneInfo.DEFAULT_TIMEZONE);
        Observation observation = new Observation(zone, noParking, true, PLATE, "SE", VehicleClass.CAR, NOW);

        assertThat(evaluator.evaluate(observation)).contains(ViolationType.NO_PARKING);
        assertThat(evaluator.assess(observation).map(Finding::type)).contains(ViolationType.NO_PARKING);
    }

    @Test
    void aSpotThatForbidsParkingSaysSo() {
        Finding finding = assess(spot("no_parking", null, 0), true, 0);

        assertThat(finding.type()).isEqualTo(ViolationType.NO_PARKING);
        assertThat(finding.ruleSummary()).isEqualTo("Parking is not allowed in this spot (spot type: no parking).");
    }

    @Test
    void aNoParkingRuleIsDescribedWithItsDaysWindowAndHolidayHandling() {
        Finding finding = assess(spot("paid", null, 0), true, 0,
                Rules.rule().weekdays(1, 2, 3, 4, 5).window("08:00", "18:00").holidays(false).noParking().build());

        assertThat(finding.ruleSummary())
                .isEqualTo("Parking is not allowed while this applies: zone rule \"rule\" (Mon-Fri 08:00-18:00, public holidays excluded).");
    }

    @Test
    void daysAreWrittenAsRunsAndAWholeWeekAsEveryDay() {
        Finding weekend = assess(spot("paid", null, 0), true, 0,
                Rules.rule().weekdays(1, 2, 3, 6, 7).window("00:00", "23:59").noParking().build());
        Finding allWeek = assess(spot("paid", null, 0), true, 0, Rules.rule().noParking().build());

        assertThat(weekend.ruleSummary()).contains("(Mon-Wed, Sat-Sun 00:00-midnight)");
        assertThat(allWeek.ruleSummary()).contains("(every day 00:00-midnight)");
    }

    @Test
    void aVehicleFilterIsPartOfTheText() {
        Finding finding = assess(spot("paid", null, 0), true, 0,
                Rules.rule().vehicles("car", "truck").window("10:00", "10:00").noParking().build());

        assertThat(finding.ruleSummary()).contains("every day all day, vehicles: car, truck)");
    }

    @Test
    void aMissingPermitNamesWhatTheSpotAndTheRuleDemand() {
        when(permits.holdsAll(anyString(), anyString(), any(Place.class), any(), any(), any())).thenReturn(false);

        Finding spotOnly = assess(spot("permit", "Resident", 0), true, 0);
        Finding both = assess(spot("permit", "resident", 0), true, 0, Rules.rule().permit("disabled").build());

        assertThat(spotOnly.type()).isEqualTo(ViolationType.WRONG_PERMIT);
        assertThat(spotOnly.ruleSummary()).isEqualTo("No valid permit was registered for the plate: the spot requires a Resident permit.");
        assertThat(both.ruleSummary()).startsWith("No valid permit was registered for the plate: the spot requires a resident permit; zone rule")
                .endsWith("requires a disabled permit.");
    }

    @Test
    void anOverstayNamesTheLimitAndWhereItCameFrom() {
        when(sessions.startOfActiveSession("SE", PLATE, Place.of(ZONE_ID, ZONE_ID))).thenReturn(Optional.of(NOW.minusSeconds(3 * 3600)));

        Finding byRule = assess(spot("paid", null, 0), true, 240, Rules.rule().maxMinutes(60).build());
        Finding bySpot = assess(spot("timed", null, 90), true, 240);
        Finding byZone = assess(spot("paid", null, 0), true, 120);

        assertThat(byRule.type()).isEqualTo(ViolationType.OVERSTAY);
        assertThat(byRule.ruleSummary()).startsWith("The stay limit is 60 minutes (zone rule").endsWith("and the parking session had lasted longer.");
        assertThat(bySpot.ruleSummary()).isEqualTo("The stay limit is 90 minutes (the limit of this spot) and the parking session had lasted longer.");
        assertThat(byZone.ruleSummary()).isEqualTo("The stay limit is 120 minutes (the limit of the zone) and the parking session had lasted longer.");
    }

    @Test
    void aBoundaryViolationNamesTheSpot() {
        Finding finding = assess(spot("paid", null, 0), false, 0);

        assertThat(finding.type()).isEqualTo(ViolationType.BOUNDARY_EXCEEDED);
        assertThat(finding.ruleSummary()).isEqualTo("The vehicle was not inside the lines of the parking spot (spot A1).");
    }

    // ---- the same decision as data (review F17) ----

    @Test
    void aNoParkingRuleIsKeptAsDataWithItsIdWindowAndRole() {
        ZoneRule rule = Rules.rule().id("11111111-1111-1111-1111-111111111111").priority(7).weekdays(5, 1, 3).window("08:00", "18:00").holidays(false)
                .vehicles("truck", "car").noParking().build();

        Finding finding = assess(spot("paid", null, 0), true, 0, rule);

        assertThat(finding.rules()).containsExactly(new AppliedRule(UUID.fromString("11111111-1111-1111-1111-111111111111"), "no_parking", "zone",
                Rules.ZONE, "rule", 7, List.of("truck", "car"), null, List.of(1, 3, 5), "08:00", "18:00", false, null, true));
    }

    @Test
    void aMissingPermitKeepsTheRuleThatDemandedItAndNothingWhenOnlyTheSpotDid() {
        when(permits.holdsAll(anyString(), anyString(), any(Place.class), any(), any(), any())).thenReturn(false);

        Finding byRule = assess(spot("paid", null, 0), true, 0, Rules.rule().permit("disabled").build());
        Finding bySpotOnly = assess(spot("permit", "resident", 0), true, 0);

        assertThat(byRule.rules()).singleElement().satisfies(r -> {
            assertThat(r.role()).isEqualTo("permit");
            assertThat(r.permitRequired()).isEqualTo("disabled");
        });
        assertThat(bySpotOnly.type()).isEqualTo(ViolationType.WRONG_PERMIT);
        assertThat(bySpotOnly.rules()).isEmpty();
    }

    @Test
    void anOverstayKeepsTheRuleThatSetTheLimitOnlyWhenARuleDid() {
        when(sessions.startOfActiveSession("SE", PLATE, Place.of(ZONE_ID, ZONE_ID))).thenReturn(Optional.of(NOW.minusSeconds(3 * 3600)));

        Finding byRule = assess(spot("paid", null, 0), true, 240, Rules.rule().maxMinutes(60).build());
        Finding bySpot = assess(spot("timed", null, 90), true, 240);
        Finding byZone = assess(spot("paid", null, 0), true, 120);

        assertThat(byRule.rules()).singleElement().satisfies(r -> {
            assertThat(r.role()).isEqualTo("max_minutes");
            assertThat(r.maxMinutes()).isEqualTo(60);
        });
        assertThat(bySpot.rules()).isEmpty();
        assertThat(byZone.rules()).isEmpty();
    }

    @Test
    void aSiteRuleIsMarkedAsOneAndHasNoZone() {
        ZoneRule siteRule = new ZoneRule(UUID.randomUUID(), null, "Place ban", 100, List.of(), null, java.util.Set.of(1, 2, 3, 4, 5, 6, 7),
                java.time.LocalTime.of(0, 0), java.time.LocalTime.of(23, 59), true, null, true);

        Finding finding = assess(spot("paid", null, 0), true, 0, siteRule);

        assertThat(finding.rules()).singleElement().satisfies(r -> {
            assertThat(r.scope()).isEqualTo("site");
            assertThat(r.zoneId()).isNull();
            assertThat(r.ruleId()).isEqualTo(siteRule.id());
        });
    }

    @Test
    void whenNoRuleDecidedTheListIsEmpty() {
        assertThat(assess(spot("no_parking", null, 0), true, 0).rules()).isEmpty();      // the spot type
        assertThat(assess(spot("paid", null, 0), false, 0).rules()).isEmpty();           // the lines of the spot
    }

    @Test
    void theTextDoesNotDependOnTheRuleIdSoLaterEditsCannotChangeIt() {
        ZoneRule rule = Rules.rule().id("11111111-1111-1111-1111-111111111111").noParking().build();

        Finding finding = assess(spot("paid", null, 0), true, 0, rule);

        assertThat(finding.ruleSummary()).doesNotContain(rule.id().toString());
    }

    // ---- validity dates and season (ADR 0047) ----

    @Test
    void theTextNamesTheDatesAndTheSeasonOfARuleThatHasThem() {
        assertThat(RuleSummaries.describe(Rules.rule().validity("2026-12-28", "2027-03-31").season("11-01", "03-31").build()))
                .isEqualTo("zone rule \"rule\" (every day 00:00-midnight, valid 2026-12-28 to 2027-03-31, season 11-01 to 03-31)");
        assertThat(RuleSummaries.describe(Rules.rule().validity("2026-12-28", null).build())).contains(", valid from 2026-12-28");
        assertThat(RuleSummaries.describe(Rules.rule().validity(null, "2027-03-31").build())).contains(", valid until 2027-03-31");
    }

    @Test
    void theTextOfARuleWithoutDatesIsUnchanged() {
        assertThat(RuleSummaries.describe(Rules.rule().build())).isEqualTo("zone rule \"rule\" (every day 00:00-midnight)");
    }

    @Test
    void theDatesAndTheSeasonOfTheRuleThatDecidedAreKeptAsData() {
        // the observation is on Monday 12 October 2026: the rule is in force then, by its dates and by its season (10-01..11-30)
        ZoneRule rule = Rules.rule().noParking().validity("2026-10-01", "2027-03-31").season("10-01", "11-30").build();

        Finding finding = assess(spot("paid", null, 0), true, 0, rule);

        assertThat(finding.rules()).singleElement().satisfies(r -> {
            assertThat(r.validFrom()).isEqualTo("2026-10-01");
            assertThat(r.validTo()).isEqualTo("2027-03-31");
            assertThat(r.seasonFrom()).isEqualTo("10-01");
            assertThat(r.seasonTo()).isEqualTo("11-30");
        });
    }

    @Test
    void aRuleThatIsNotInForceOnTheDayOfTheObservationDecidesNothing() {
        ZoneRule notYet = Rules.rule().noParking().validity("2026-10-13", null).build();
        ZoneRule over = Rules.rule().noParking().validity(null, "2026-10-11").build();
        ZoneRule outOfSeason = Rules.rule().noParking().season("11-01", "03-31").build();

        assertThat(evaluator.assess(observation(notYet))).isEmpty();
        assertThat(evaluator.assess(observation(over))).isEmpty();
        assertThat(evaluator.assess(observation(outOfSeason))).isEmpty();
    }

    private Observation observation(ZoneRule rule) {
        when(ruleCache.rulesOf(Place.of(ZONE_ID, ZONE_ID))).thenReturn(List.of(rule));
        ZoneInfo zone = new ZoneInfo("Storgatan 1", 0, "SE", ZoneInfo.DEFAULT_TIMEZONE);
        return new Observation(zone, spot("paid", null, 0), true, PLATE, "SE", VehicleClass.CAR, NOW);
    }

    @Test
    void aRuleWithoutDatesKeepsNullDatesInTheData() {
        Finding finding = assess(spot("paid", null, 0), true, 0, Rules.rule().noParking().build());

        assertThat(finding.rules()).singleElement().satisfies(r -> {
            assertThat(r.validFrom()).isNull();
            assertThat(r.validTo()).isNull();
            assertThat(r.seasonFrom()).isNull();
            assertThat(r.seasonTo()).isNull();
        });
    }
}
