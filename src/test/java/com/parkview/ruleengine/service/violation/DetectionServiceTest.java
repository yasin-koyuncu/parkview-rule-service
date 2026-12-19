package com.parkview.ruleengine.service.violation;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.domain.type.ResolutionReason;
import com.parkview.ruleengine.domain.type.VehicleClass;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.AppliedRule;
import com.parkview.ruleengine.domain.value.BoundaryCheckResult;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.dto.event.VehicleDetectedEvent;
import com.parkview.ruleengine.engine.Finding;
import com.parkview.ruleengine.engine.Observation;
import com.parkview.ruleengine.engine.ViolationEvaluator;
import com.parkview.ruleengine.geometry.Polygon;
import com.parkview.ruleengine.service.TestFixtures;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import com.parkview.ruleengine.service.cache.SpotCacheService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DetectionServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");
    private static final String ZONE = TestFixtures.ZONE;
    private static final String PLATE = TestFixtures.PLATE;
    private static final Place PLACE = Place.of(ZONE, ZONE);
    private static final List<List<Double>> SQUARE =
            List.of(List.of(0.0, 0.0), List.of(0.0, 10.0), List.of(10.0, 10.0), List.of(10.0, 0.0));

    private final SpotCacheService spotCache = mock(SpotCacheService.class);
    private final RuleCacheService ruleCache = mock(RuleCacheService.class);
    private final BoundaryService boundary = mock(BoundaryService.class);
    private final ViolationEvaluator evaluator = mock(ViolationEvaluator.class);
    private final ViolationOpener opener = mock(ViolationOpener.class);
    private final ViolationResolver resolver = mock(ViolationResolver.class);
    private final ParkingSpot spot = TestFixtures.spot("permit", "resident", 0, 0);
    private final ZoneInfo zoneInfo = ZoneInfo.unknown();
    private DetectionService service;

    @BeforeEach
    void setUp() {
        service = new DetectionService(spotCache, ruleCache, boundary, evaluator, opener, resolver, TestFixtures.properties(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(spotCache.spotsOf(ZONE, null)).thenReturn(List.of(spot));
        // an event that names only the zone: the zone of the fixtures is its own site
        when(ruleCache.resolve(any(Place.class))).thenAnswer(invocation -> {
            Place named = invocation.getArgument(0);
            return named.hasSite() || !ZONE.equals(named.zoneId()) ? named : Place.of(ZONE, ZONE);
        });
        when(ruleCache.placeOf(Place.of(ZONE, ZONE))).thenReturn(zoneInfo);
    }

    private static VehicleDetectedEvent event(String plate, List<List<Double>> polygon, String vehicleClass) {
        return new VehicleDetectedEvent("cam-1", ZONE, plate, polygon, null, null, 0.9, 0.9, NOW.toEpochMilli(), vehicleClass, null);
    }

    private static VehicleDetectedEvent eventOnView(UUID viewId) {
        return new VehicleDetectedEvent("cam-1", ZONE, PLATE, SQUARE, null, null, 0.9, 0.9, NOW.toEpochMilli(), null, viewId);
    }

    private void parkedInSpot(boolean insideLines) {
        when(boundary.check(any(Polygon.class), eq(List.of(spot))))
                .thenReturn(Optional.of(new BoundaryCheckResult(spot, 1.0, 1.0, insideLines)));
    }

    private static VehicleDetectedEvent eventOfCountry(String country, String plate) {
        return new VehicleDetectedEvent("cam-1", ZONE, plate, country, SQUARE, null, null, 0.9, 0.9, NOW.toEpochMilli(), null, null, null);
    }

    private Observation assessedObservation() {
        ArgumentCaptor<Observation> captured = ArgumentCaptor.forClass(Observation.class);
        verify(evaluator).assess(captured.capture());
        return captured.getValue();
    }

    @Test
    void theRulesThatDecidedTheFindingAreHandedToTheOpenerWithTheText() {
        parkedInSpot(true);
        var rule = new AppliedRule(UUID.randomUUID(), "no_parking", "zone", "z1", "Night ban", 10, List.of(), null, List.of(1, 2), "22:00", "06:00", true, null, true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.NO_PARKING, "summary", List.of(rule))));

        service.process(eventOfCountry("SE", PLATE));

        verify(opener).confirm(spot, ViolationType.NO_PARKING, "SE", PLATE, "cam-1", "summary", List.of(rule), NOW);
    }

    @Test
    void anEventWithoutACountryIsASwedishPlate() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.WRONG_PERMIT, "summary")));

        service.process(eventOfCountry(null, PLATE));

        assertThat(assessedObservation().plateCountry()).isEqualTo("SE");
        verify(opener).confirm(spot, ViolationType.WRONG_PERMIT, "SE", PLATE, "cam-1", "summary", List.of(), NOW);
        verify(resolver).resolveOthers("SE", PLATE, PLACE, spot.id(), ViolationType.WRONG_PERMIT, ResolutionReason.CORRECTED);
    }

    @Test
    void theObservationAndTheViolationCarryTheCountryOfThePlateNotTheOneOfTheZone() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.WRONG_PERMIT, "summary")));

        service.process(eventOfCountry("NO", PLATE));

        Observation observation = assessedObservation();
        assertThat(observation.zone().country()).isEqualTo("SE");      // the zone the car stands in is Swedish ...
        assertThat(observation.plateCountry()).isEqualTo("NO");        // ... the plate is Norwegian
        verify(opener).confirm(spot, ViolationType.WRONG_PERMIT, "NO", PLATE, "cam-1", "summary", List.of(), NOW);
        verify(resolver).resolveOthers("NO", PLATE, PLACE, spot.id(), ViolationType.WRONG_PERMIT, ResolutionReason.CORRECTED);
        verify(opener, never()).confirm(any(), any(), eq("SE"), anyString(), anyString(), any(), any(), any());
    }

    @Test
    void aCarThatLeftTheSpotsResolvesTheViolationsOfItsOwnCountryOnly() {
        when(boundary.check(any(Polygon.class), eq(List.of(spot)))).thenReturn(Optional.empty());

        service.process(eventOfCountry("NO", PLATE));

        verify(resolver).resolveUnconfirmed(eq("NO"), eq(PLATE), eq(PLACE), any(Instant.class), eq(ResolutionReason.LEFT));
        verify(resolver, never()).resolveUnconfirmed(eq("SE"), anyString(), any(), any(), any());
        verify(resolver, never()).resolveOthers(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aViolationIsConfirmedAndEverythingElseOfThePlateIsCorrected() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.WRONG_PERMIT, "summary")));

        service.process(event("abc 123", SQUARE, null));

        InOrder order = inOrder(opener, resolver);
        order.verify(opener).confirm(spot, ViolationType.WRONG_PERMIT, "SE", PLATE, "cam-1", "summary", List.of(), NOW);
        order.verify(resolver).resolveOthers("SE", PLATE, PLACE, spot.id(), ViolationType.WRONG_PERMIT, ResolutionReason.CORRECTED);
    }

    @Test
    void aDifferentTypeThanBeforeOpensTheNewViolationAndResolvesTheOthers() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.OVERSTAY, "summary")));

        service.process(event(PLATE, SQUARE, "car"));

        verify(opener).confirm(spot, ViolationType.OVERSTAY, "SE", PLATE, "cam-1", "summary", List.of(), NOW);
        verify(resolver).resolveOthers("SE", PLATE, PLACE, spot.id(), ViolationType.OVERSTAY, ResolutionReason.CORRECTED);
    }

    @Test
    void theEvaluatorGetsTheSpotTheZoneThePlateTheDetectorClassAndTheClockTime() {
        parkedInSpot(false);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.empty());

        service.process(event("abc 123", SQUARE, "motorcycle"));

        ArgumentCaptor<Observation> captured = ArgumentCaptor.forClass(Observation.class);
        verify(evaluator).assess(captured.capture());
        Observation observation = captured.getValue();
        assertThat(observation.spot()).isEqualTo(spot);
        assertThat(observation.zone()).isEqualTo(zoneInfo);
        assertThat(observation.insideLines()).isFalse();
        assertThat(observation.plate()).isEqualTo(PLATE);
        assertThat(observation.detectedClass()).isEqualTo(VehicleClass.MOTORCYCLE);
        assertThat(observation.at()).isEqualTo(NOW);
    }

    @Test
    void anUnknownDetectorClassIsPassedOnAsUnknown() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.empty());

        service.process(event(PLATE, SQUARE, "hovercraft"));

        ArgumentCaptor<Observation> captured = ArgumentCaptor.forClass(Observation.class);
        verify(evaluator).assess(captured.capture());
        assertThat(captured.getValue().detectedClass()).isNull();
    }

    @Test
    void noViolationResolvesOpenViolationsAsCorrected() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.empty());

        service.process(event(PLATE, SQUARE, null));

        verify(opener, never()).confirm(any(), any(), anyString(), anyString(), anyString(), any(), any(), any());
        verify(resolver).resolveOthers("SE", PLATE, PLACE, null, null, ResolutionReason.CORRECTED);
    }

    @Test
    void aVehicleOutsideAllSpotsResolvesOpenViolationsAsLeftWithoutEvaluating() {
        when(boundary.check(any(Polygon.class), any())).thenReturn(Optional.empty());

        service.process(event(PLATE, SQUARE, null));

        verify(resolver).resolveUnconfirmed(eq("SE"), eq(PLATE), eq(PLACE), any(Instant.class), eq(ResolutionReason.LEFT));
        verify(resolver, never()).resolveOthers(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(evaluator);
    }

    @Test
    void anObservationAtASiteWithoutAZoneIsMatchedAgainstTheSpotsOfTheSite() {
        when(spotCache.spotsOf("s1", null)).thenReturn(List.of());

        service.process(new VehicleDetectedEvent("cam-9", null, PLATE, null, SQUARE, null, null, 0.9, 0.9, NOW.toEpochMilli(), null, null, "s1"));

        verify(spotCache).spotsOf("s1", null);
        verifyNoInteractions(boundary, evaluator, opener, resolver);
    }

    @Test
    void observationsWithoutAPlateAreIgnored() {
        service.process(event(null, SQUARE, null));
        service.process(event("  ", SQUARE, null));

        verifyNoInteractions(boundary, evaluator, opener, resolver);
    }

    @Test
    void zonesWithoutSpotsAreSkipped() {
        when(spotCache.spotsOf(ZONE, null)).thenReturn(List.of());

        service.process(event(PLATE, SQUARE, null));

        verifyNoInteractions(boundary, evaluator, opener, resolver);
    }

    @Test
    void anUnusablePolygonIsDiscarded() {
        service.process(event(PLATE, List.of(List.of(0.0, 0.0), List.of(1.0), List.of(2.0, 2.0)), null));

        verifyNoInteractions(boundary, evaluator, opener, resolver);
    }

    @Test
    void anObservationOnAViewIsMatchedAgainstTheSpotsOfThatViewOnly() {
        UUID viewId = UUID.randomUUID();
        ParkingSpot viewSpot = TestFixtures.spot("no_parking", null, 0, 0);
        when(spotCache.spotsOf(ZONE, viewId)).thenReturn(List.of(viewSpot));
        when(boundary.check(any(Polygon.class), eq(List.of(viewSpot))))
                .thenReturn(Optional.of(new BoundaryCheckResult(viewSpot, 1.0, 1.0, true)));
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.NO_PARKING, "summary")));

        service.process(eventOnView(viewId));

        verify(spotCache).spotsOf(ZONE, viewId);
        verify(spotCache, never()).spotsOf(ZONE, null);
        verify(boundary, never()).check(any(Polygon.class), eq(List.of(spot)));
        verify(opener).confirm(viewSpot, ViolationType.NO_PARKING, "SE", PLATE, "cam-1", "summary", List.of(), NOW);
    }

    @Test
    void aLegacyObservationNeverSeesTheSpotsOfAView() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.empty());

        service.process(event(PLATE, SQUARE, null));

        verify(spotCache).spotsOf(ZONE, null);
        verify(spotCache, never()).spotsOf(eq(ZONE), any(UUID.class));
    }

    @Test
    void aViewWithoutSpotsIsSkippedEvenWhenTheZoneHasLegacySpots() {
        UUID viewId = UUID.randomUUID();
        when(spotCache.spotsOf(ZONE, viewId)).thenReturn(List.of());

        service.process(eventOnView(viewId));

        verifyNoInteractions(boundary, evaluator, opener, resolver);
    }


    private static VehicleDetectedEvent eventAt(Instant observed) {
        return new VehicleDetectedEvent("cam-1", ZONE, PLATE, SQUARE, null, null, 0.9, 0.9, observed.toEpochMilli(), null, null);
    }

    @Test
    void anObservationOlderThanTheMaximumAgeIsDroppedWithoutTouchingAnything() {
        parkedInSpot(true);

        service.process(eventAt(NOW.minusSeconds(601)));

        verifyNoInteractions(opener, resolver, evaluator, boundary);
    }

    @Test
    void anObservationJustWithinTheMaximumAgeIsProcessedWithItsOwnTime() {
        parkedInSpot(true);
        Instant seen = NOW.minusSeconds(600);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.WRONG_PERMIT, "summary")));

        service.process(eventAt(seen));

        ArgumentCaptor<Observation> captured = ArgumentCaptor.forClass(Observation.class);
        verify(evaluator).assess(captured.capture());
        assertThat(captured.getValue().at()).isEqualTo(seen);
        verify(opener).confirm(spot, ViolationType.WRONG_PERMIT, "SE", PLATE, "cam-1", "summary", List.of(), seen);
    }

    @Test
    void aTimeInTheFutureIsClampedToNowAndAMissingTimeCountsAsNow() {
        parkedInSpot(true);
        when(evaluator.assess(any(Observation.class))).thenReturn(Optional.of(new Finding(ViolationType.WRONG_PERMIT, "summary")));

        service.process(eventAt(NOW.plusSeconds(3600)));
        service.process(new VehicleDetectedEvent("cam-1", ZONE, PLATE, SQUARE, null, null, 0.9, 0.9, 0L, null, null));

        verify(opener, org.mockito.Mockito.times(2)).confirm(spot, ViolationType.WRONG_PERMIT, "SE", PLATE, "cam-1", "summary", List.of(), NOW);
    }
}
