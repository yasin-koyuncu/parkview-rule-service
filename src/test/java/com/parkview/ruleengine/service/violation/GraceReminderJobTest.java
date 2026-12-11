package com.parkview.ruleengine.service.violation;

import com.parkview.platform.outbox.OutboxService;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.dto.event.ViolationGraceEndingEvent;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.repository.ViolationRepository;
import com.parkview.ruleengine.service.TestFixtures;
import com.parkview.ruleengine.service.TestTransactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Duration;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GraceReminderJobTest {

    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");

    private final ViolationRepository violations = mock(ViolationRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final ZoneDirectory zones = mock(ZoneDirectory.class);
    private final SiteDirectory sites = mock(SiteDirectory.class);

    @BeforeEach
    void setUp() {
        when(zones.addressOf(anyString())).thenReturn(Optional.of("Storgatan 1"));
        when(sites.addressOf(anyString())).thenReturn(Optional.of("Torget 3"));
    }

    private GraceReminderJob job(int minutes) {
        return new GraceReminderJob(violations, new ViolationEvents(outbox, zones, sites), TestFixtures.properties(), Clock.fixed(NOW, ZoneOffset.UTC),
                TestTransactions.template(), minutes);
    }

    private Violation endingIn(Duration left) {
        Violation v = TestFixtures.violation(ViolationType.WRONG_PERMIT, NOW.minusSeconds(600), NOW.plus(left));
        when(violations.findById(v.getId())).thenReturn(Optional.of(v));
        when(violations.markReminded(v.getId(), NOW)).thenReturn(1);
        return v;
    }

    @Test
    void asksForViolationsWhoseGraceEndsWithinTheWindowAndThatAreStillSeen() {
        when(violations.findDueForReminder(any(), any(), any(), any(Pageable.class))).thenReturn(List.of());

        job(2).remindBatch();

        // window [now, now + 2 min]; seen within the fine freshness (120 s)
        verify(violations).findDueForReminder(eq(NOW), eq(NOW.plus(Duration.ofMinutes(2))), eq(NOW.minusSeconds(120)), any(Pageable.class));
    }

    @Test
    void publishesOneEventWithTheMinutesLeftRoundedUp() {
        Violation v = endingIn(Duration.ofSeconds(90));
        when(violations.findDueForReminder(any(), any(), any(), any(Pageable.class))).thenReturn(List.of(v.getId()));

        assertThat(job(2).remindBatch()).isEqualTo(1);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).enqueue(eq(ViolationEvents.AGGREGATE_VIOLATION), eq(v.getId()), eq(RuleEvents.VIOLATION_TOPIC), eq("violation.grace.ending"), payload.capture());
        ViolationGraceEndingEvent event = (ViolationGraceEndingEvent) payload.getValue();
        assertThat(event.violationId()).isEqualTo(v.getId());
        assertThat(event.plate()).isEqualTo(TestFixtures.PLATE);
        assertThat(event.country()).isEqualTo("SE");
        assertThat(event.violationType()).isEqualTo(ViolationType.WRONG_PERMIT);
        assertThat(event.zoneAddress()).isEqualTo("Storgatan 1");
        assertThat(event.siteAddress()).isEqualTo("Torget 3");
        assertThat(event.graceEndsAt()).isEqualTo(NOW.plusSeconds(90).toEpochMilli());
        assertThat(event.minutesLeft()).isEqualTo(2);
        assertThat(event.timestamp()).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void lessThanAMinuteLeftSaysOneMinute() {
        Violation v = endingIn(Duration.ofSeconds(20));
        when(violations.findDueForReminder(any(), any(), any(), any(Pageable.class))).thenReturn(List.of(v.getId()));

        job(2).remindBatch();

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).enqueue(anyString(), any(UUID.class), anyString(), anyString(), payload.capture());
        assertThat(((ViolationGraceEndingEvent) payload.getValue()).minutesLeft()).isEqualTo(1);
    }

    @Test
    void aViolationAnotherInstanceAlreadyClaimedGetsNoSecondEvent() {
        Violation v = endingIn(Duration.ofSeconds(90));
        when(violations.markReminded(v.getId(), NOW)).thenReturn(0);
        when(violations.findDueForReminder(any(), any(), any(), any(Pageable.class))).thenReturn(List.of(v.getId()));

        assertThat(job(2).remindBatch()).isZero();

        verifyNoInteractions(outbox);
    }

    @Test
    void aFailureOnOneViolationDoesNotStopTheOthers() {
        Violation broken = endingIn(Duration.ofSeconds(60));
        Violation fine = endingIn(Duration.ofSeconds(80));
        when(violations.findById(broken.getId())).thenReturn(Optional.empty());
        when(violations.findDueForReminder(any(), any(), any(), any(Pageable.class))).thenReturn(List.of(broken.getId(), fine.getId()));

        assertThat(job(2).remindBatch()).isEqualTo(1);

        verify(outbox).enqueue(anyString(), eq(fine.getId()), anyString(), anyString(), any());
    }

    @Test
    void zeroMinutesTurnsTheReminderOff() {
        assertThat(job(0).remindBatch()).isZero();

        verify(violations, never()).findDueForReminder(any(), any(), any(), any(Pageable.class));
        verifyNoInteractions(outbox);
    }
}
