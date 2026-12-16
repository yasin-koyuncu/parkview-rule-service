package com.parkview.ruleengine.service.violation;

import com.parkview.platform.outbox.OutboxService;
import com.parkview.ruleengine.client.PlateOwnerDirectory;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.event.PermitExpiringEvent;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.repository.PlatePermitRepository;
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
import static org.mockito.Mockito.when;

class PermitExpiryReminderJobTest {

    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();

    private final PlatePermitRepository permits = mock(PlatePermitRepository.class);
    private final PlateOwnerDirectory owners = mock(PlateOwnerDirectory.class);
    private final SiteDirectory sites = mock(SiteDirectory.class);
    private final OutboxService outbox = mock(OutboxService.class);

    @BeforeEach
    void setUp() {
        when(owners.ownerOf(anyString(), anyString())).thenReturn(Optional.of(OWNER));
        when(sites.addressOf(anyString())).thenReturn(Optional.of("Torget 3"));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(permits.findDueForUrgentNotice(any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(permits.claimSoonNotice(any(), any())).thenReturn(1);
        when(permits.claimUrgentNotice(any(), any())).thenReturn(1);
        when(permits.countTakingOver(any())).thenReturn(0L);
    }

    private PermitExpiryReminderJob job(int soonDays, int urgentHours) {
        return new PermitExpiryReminderJob(permits, owners, sites, outbox, Clock.fixed(NOW, ZoneOffset.UTC), TestTransactions.template(), soonDays, urgentHours);
    }

    /** A permit that was granted {@code length} before it ends in {@code left}; it gets an id so that the claims can name it. */
    private PlatePermit permit(Duration left, Duration length) {
        PlatePermit p = PlatePermit.grant("ABC123", "SE", "resident", "p1", "z1", null, NOW.plus(left).minus(length), NOW.plus(left), "admin");
        try {
            var id = PlatePermit.class.getDeclaredField("id");
            id.setAccessible(true);
            id.set(p, UUID.randomUUID());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return p;
    }

    private PermitExpiringEvent published() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).enqueue(eq("permit"), any(UUID.class), eq(RuleEvents.VIOLATION_TOPIC), eq(RuleEvents.PERMIT_EXPIRING), payload.capture());
        return (PermitExpiringEvent) payload.getValue();
    }

    @Test
    void asksForThePermitsThatEndWithinEachWindow() {
        job(7, 24).remindBatch();

        verify(permits).findDueForUrgentNotice(eq(NOW), eq(NOW.plus(Duration.ofHours(24))), any(Pageable.class));
        verify(permits).findDueForSoonNotice(eq(NOW), eq(NOW.plus(Duration.ofDays(7))), any(Pageable.class));
    }

    @Test
    void tellsOfAPermitThatEndsInSixDaysOnceWithTheHoursLeftRoundedUp() {
        PlatePermit p = permit(Duration.ofDays(6).plusMinutes(30), Duration.ofDays(365));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(p));

        assertThat(job(7, 24).remindBatch()).isEqualTo(1);

        PermitExpiringEvent e = published();
        assertThat(e.stage()).isEqualTo("SOON");
        assertThat(e.permitId()).isEqualTo(p.getId());
        assertThat(e.userId()).isEqualTo(OWNER);
        assertThat(e.plate()).isEqualTo("ABC123");
        assertThat(e.country()).isEqualTo("SE");
        assertThat(e.permitType()).isEqualTo("resident");
        assertThat(e.siteId()).isEqualTo("p1");
        assertThat(e.siteAddress()).isEqualTo("Torget 3");
        assertThat(e.zoneId()).isEqualTo("z1");
        assertThat(e.validTo()).isEqualTo(p.getValidTo().toEpochMilli());
        assertThat(e.hoursLeft()).isEqualTo(6 * 24 + 1);
        assertThat(e.timestamp()).isEqualTo(NOW.toEpochMilli());
        verify(permits).claimSoonNotice(p.getId(), NOW);
        verify(permits, never()).claimUrgentNotice(any(), any());
    }

    @Test
    void theSecondNoticeClosesTheFirstSoAPermitFoundLateGetsOneNotice() {
        PlatePermit p = permit(Duration.ofHours(5), Duration.ofDays(365));
        when(permits.findDueForUrgentNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(p));
        // the first query does not see it any more: the urgent claim set both columns
        assertThat(job(7, 24).remindBatch()).isEqualTo(1);

        PermitExpiringEvent e = published();
        assertThat(e.stage()).isEqualTo("URGENT");
        assertThat(e.hoursLeft()).isEqualTo(5);
        verify(permits).claimUrgentNotice(p.getId(), NOW);
        verify(permits, never()).claimSoonNotice(any(), any());
    }

    @Test
    void aPermitThatEndsInUnderAnHourSaysOneHour() {
        PlatePermit p = permit(Duration.ofMinutes(20), Duration.ofDays(30));
        when(permits.findDueForUrgentNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(p));

        job(7, 24).remindBatch();

        assertThat(published().hoursLeft()).isEqualTo(1);
    }

    @Test
    void aPermitThatWasNeverLongerThanTheWindowIsClaimedButNotAnnounced() {
        PlatePermit threeDays = permit(Duration.ofDays(2), Duration.ofDays(3));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(threeDays));

        assertThat(job(7, 24).remindBatch()).isZero();

        verify(permits).claimSoonNotice(threeDays.getId(), NOW);          // so the sweep does not come back to it
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void aShortPermitStillGetsTheSecondNoticeWhenItIsLongerThanItsWindow() {
        PlatePermit threeDays = permit(Duration.ofHours(20), Duration.ofDays(3));
        when(permits.findDueForUrgentNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(threeDays));

        assertThat(job(7, 24).remindBatch()).isEqualTo(1);
        assertThat(published().stage()).isEqualTo("URGENT");
    }

    @Test
    void aPermitOfOneDayOrLessGetsNoNotice() {
        PlatePermit day = permit(Duration.ofHours(3), Duration.ofHours(24));
        when(permits.findDueForUrgentNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(day));

        assertThat(job(7, 24).remindBatch()).isZero();

        verify(permits).claimUrgentNotice(day.getId(), NOW);
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void aPermitThatAnotherOneTakesOverFromIsClaimedButNotAnnounced() {
        PlatePermit p = permit(Duration.ofDays(3), Duration.ofDays(365));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(p));
        when(permits.countTakingOver(p.getId())).thenReturn(1L);

        assertThat(job(7, 24).remindBatch()).isZero();

        verify(permits).claimSoonNotice(p.getId(), NOW);
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void aPermitWhosePlateNobodyHasRegisteredAnyMoreIsNotClaimed() {
        PlatePermit p = permit(Duration.ofDays(3), Duration.ofDays(365));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(p));
        when(owners.ownerOf("SE", "ABC123")).thenReturn(Optional.empty());

        assertThat(job(7, 24).remindBatch()).isZero();

        verify(permits, never()).claimSoonNotice(any(), any());
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void doesNothingWhenAnotherInstanceClaimedThePermitFirst() {
        PlatePermit p = permit(Duration.ofDays(3), Duration.ofDays(365));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(p));
        when(permits.claimSoonNotice(p.getId(), NOW)).thenReturn(0);

        assertThat(job(7, 24).remindBatch()).isZero();

        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void aFailureOnOnePermitDoesNotStopTheOthers() {
        PlatePermit bad = permit(Duration.ofDays(3), Duration.ofDays(365));
        PlatePermit good = permit(Duration.ofDays(4), Duration.ofDays(365));
        when(permits.findDueForSoonNotice(any(), any(), any(Pageable.class))).thenReturn(List.of(bad, good));
        when(owners.ownerOf("SE", "ABC123")).thenThrow(new IllegalStateException("boom")).thenReturn(Optional.of(OWNER));

        assertThat(job(7, 24).remindBatch()).isEqualTo(1);
    }

    @Test
    void eachNoticeCanBeSwitchedOffOnItsOwn() {
        job(0, 24).remindBatch();
        verify(permits).findDueForUrgentNotice(any(), any(), any(Pageable.class));
        verify(permits, never()).findDueForSoonNotice(any(), any(), any(Pageable.class));

        org.mockito.Mockito.clearInvocations(permits);
        job(7, 0).remindBatch();
        verify(permits, never()).findDueForUrgentNotice(any(), any(), any(Pageable.class));
        verify(permits).findDueForSoonNotice(any(), any(), any(Pageable.class));
    }
}
