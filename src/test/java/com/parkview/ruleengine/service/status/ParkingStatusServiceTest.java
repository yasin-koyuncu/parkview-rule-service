package com.parkview.ruleengine.service.status;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.ActiveSessionDirectory;
import com.parkview.ruleengine.client.ActiveSessionDirectory.ActiveSession;
import com.parkview.ruleengine.client.TariffDirectory;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.engine.ParkingMode;
import com.parkview.ruleengine.engine.ParkingStatus;
import com.parkview.ruleengine.engine.ParkingStatusEvaluator;
import com.parkview.ruleengine.repository.ViolationRepository;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ParkingStatusServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-12T08:00:00Z");

    private final ActiveSessionDirectory sessions = mock(ActiveSessionDirectory.class);
    private final RuleCacheService ruleCache = mock(RuleCacheService.class);
    private final TariffDirectory tariffs = mock(TariffDirectory.class);
    private final ParkingStatusEvaluator evaluator = mock(ParkingStatusEvaluator.class);
    private final ViolationRepository violations = mock(ViolationRepository.class);
    private ParkingStatusService service;

    private final UUID sessionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ParkingStatusService(sessions, ruleCache, tariffs, evaluator, violations, Clock.fixed(NOW, ZoneOffset.UTC));
        when(ruleCache.rulesOf(any(Place.class))).thenReturn(List.of());
        when(ruleCache.placeOf(any(Place.class))).thenReturn(ZoneInfo.unknown());
        when(tariffs.pricePerHourOf(any(Place.class))).thenReturn(Optional.of(20));
        when(evaluator.evaluate(any(), any(), any(), any(), eq(NOW))).thenAnswer(inv -> new ParkingStatus(sessionId, ParkingMode.PAID,
                com.parkview.ruleengine.country.DayType.WEEKDAY, 20, null, null, null, null, null, null, null));
    }

    private static Violation violation(ViolationType type, UUID session, Instant graceUntil) {
        return Violation.open(UUID.randomUUID(), "site-1", "zone-1", "ABC123", "SE", null, type, NOW.minusSeconds(60), graceUntil, null, session);
    }

    private void oneSession() {
        when(sessions.activeSessionsOf("SE", "ABC123")).thenReturn(List.of(new ActiveSession(sessionId, "site-1", "zone-1", NOW.minusSeconds(1800))));
    }

    @Test
    void aParkingWithoutAViolationHasTheStatusOfTheRules() {
        oneSession();
        when(violations.findActiveByPlateAndSiteAndZone(anyString(), anyString(), anyString(), anyString())).thenReturn(List.of());

        List<ParkingStatus> result = service.ofPlate("SE", "ABC123", null);

        assertThat(result).singleElement().satisfies(s -> {
            assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
            assertThat(s.violation()).isNull();
            assertThat(s.graceEndsAt()).isNull();
        });
    }

    @Test
    void anOpenViolationOfTheSessionGivesTheEndOfItsGrace() {
        oneSession();
        Instant graceUntil = NOW.plusSeconds(300);
        when(violations.findActiveByPlateAndSiteAndZone("SE", "ABC123", "site-1", "zone-1"))
                .thenReturn(List.of(violation(ViolationType.OVERSTAY, sessionId, graceUntil)));

        ParkingStatus s = service.ofPlate("SE", "ABC123", null).get(0);

        assertThat(s.violation()).isEqualTo(ViolationType.OVERSTAY);
        assertThat(s.graceEndsAt()).isEqualTo(graceUntil);
        assertThat(s.mode()).isEqualTo(ParkingMode.PAID);
    }

    @Test
    void aWrongPermitViolationMakesThePermitMissingAndANoParkingOneProhibited() {
        oneSession();
        when(violations.findActiveByPlateAndSiteAndZone(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(List.of(violation(ViolationType.WRONG_PERMIT, sessionId, NOW.plusSeconds(600))));
        assertThat(service.ofPlate("SE", "ABC123", null).get(0).mode()).isEqualTo(ParkingMode.PERMIT_MISSING);

        when(violations.findActiveByPlateAndSiteAndZone(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(List.of(violation(ViolationType.NO_PARKING, sessionId, NOW.plusSeconds(300))));
        assertThat(service.ofPlate("SE", "ABC123", null).get(0).mode()).isEqualTo(ParkingMode.PROHIBITED);
    }

    @Test
    void aViolationOfAnotherSessionIsNotThisParkingsButOneWithoutASessionIs() {
        oneSession();
        when(violations.findActiveByPlateAndSiteAndZone(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(List.of(violation(ViolationType.OVERSTAY, UUID.randomUUID(), NOW.plusSeconds(60))));
        assertThat(service.ofPlate("SE", "ABC123", null).get(0).violation()).isNull();

        when(violations.findActiveByPlateAndSiteAndZone(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(List.of(violation(ViolationType.OVERSTAY, null, NOW.plusSeconds(60))));
        assertThat(service.ofPlate("SE", "ABC123", null).get(0).violation()).isEqualTo(ViolationType.OVERSTAY);
    }

    @Test
    void anOperatorSeesOnlyTheParkingsAtTheirSites() {
        oneSession();
        when(violations.findActiveByPlateAndSiteAndZone(anyString(), anyString(), anyString(), anyString())).thenReturn(List.of());

        assertThat(service.ofPlate("SE", "ABC123", List.of("site-1"))).hasSize(1);
        assertThat(service.ofPlate("SE", "ABC123", List.of("site-2"))).isEmpty();
        assertThat(service.ofPlate("SE", "ABC123", List.of())).isEmpty();
    }

    @Test
    void aSessionWithoutAZoneLooksAtTheViolationsOfTheSite() {
        when(sessions.activeSessionsOf("SE", "ABC123")).thenReturn(List.of(new ActiveSession(sessionId, "site-1", null, NOW.minusSeconds(60))));
        when(violations.findActiveByPlateAndSite("SE", "ABC123", "site-1"))
                .thenReturn(List.of(violation(ViolationType.OVERSTAY, sessionId, NOW.plusSeconds(120))));

        assertThat(service.ofPlate("SE", "ABC123", null).get(0).graceEndsAt()).isEqualTo(NOW.plusSeconds(120));
    }
}
