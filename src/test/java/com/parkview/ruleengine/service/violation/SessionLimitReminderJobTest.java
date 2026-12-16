package com.parkview.ruleengine.service.violation;

import com.parkview.platform.outbox.OutboxService;
import com.parkview.ruleengine.client.ActiveSessionDirectory.ActiveSession;
import com.parkview.ruleengine.client.PlateOwnerDirectory;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.dto.event.SessionLimitEndingEvent;
import com.parkview.ruleengine.engine.ParkingMode;
import com.parkview.ruleengine.engine.ParkingStatus;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.readmodel.SessionView;
import com.parkview.ruleengine.readmodel.SessionViewRepository;
import com.parkview.ruleengine.repository.SessionLimitNoticeRepository;
import com.parkview.ruleengine.service.TestTransactions;
import com.parkview.ruleengine.service.status.ParkingStatusService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionLimitReminderJobTest {

    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();

    private final SessionViewRepository sessions = mock(SessionViewRepository.class);
    private final SessionLimitNoticeRepository notices = mock(SessionLimitNoticeRepository.class);
    private final ParkingStatusService statuses = mock(ParkingStatusService.class);
    private final PlateOwnerDirectory owners = mock(PlateOwnerDirectory.class);
    private final SiteDirectory sites = mock(SiteDirectory.class);
    private final OutboxService outbox = mock(OutboxService.class);

    @BeforeEach
    void setUp() {
        when(owners.ownerOf(anyString(), anyString())).thenReturn(Optional.of(OWNER));
        when(sites.addressOf(anyString())).thenReturn(Optional.of("Torget 3"));
        when(sessions.findUnannounced(any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(notices.claim(any(), any())).thenReturn(1);
    }

    private SessionLimitReminderJob job(int minutes) {
        return new SessionLimitReminderJob(sessions, notices, statuses, owners, sites, outbox, Clock.fixed(NOW, ZoneOffset.UTC),
                TestTransactions.template(), minutes);
    }

    private static void set(Object target, String field, Object value) {
        try {
            var f = SessionView.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SessionView session(String plate, Instant startedAt) {
        try {
            var c = SessionView.class.getDeclaredConstructor();
            c.setAccessible(true);
            SessionView s = c.newInstance();
            set(s, "id", UUID.randomUUID());
            set(s, "plate", plate);
            set(s, "country", "SE");
            set(s, "siteId", "site-1");
            set(s, "zoneId", "zone-1");
            set(s, "startedAt", startedAt);
            return s;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the rules say about a parking: the mode, the limit in minutes and the moment it is reached. */
    private void rules(SessionView s, ParkingMode mode, Integer limitMinutes, Instant limitAt) {
        when(statuses.ruleStatusOf(eq("SE"), eq(s.getPlate()), any(ActiveSession.class), eq(NOW)))
                .thenReturn(new ParkingStatus(s.getId(), mode, DayType.WEEKDAY, 20, limitMinutes, null, null, limitAt, null, null, null));
    }

    private SessionLimitEndingEvent published() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).enqueue(eq("session"), any(UUID.class), eq(RuleEvents.VIOLATION_TOPIC), eq(RuleEvents.SESSION_LIMIT_ENDING), payload.capture());
        return (SessionLimitEndingEvent) payload.getValue();
    }

    private SessionView due(Duration left, int limitMinutes) {
        SessionView s = session("ABC123", NOW.plus(left).minus(Duration.ofMinutes(limitMinutes)));
        when(sessions.findUnannounced(any(), any(), any(Pageable.class))).thenReturn(List.of(s));
        rules(s, ParkingMode.PAID, limitMinutes, NOW.plus(left));
        return s;
    }

    @Test
    void tellsOfAParkingThatReachesItsLimitWithinTheWindowOnce() {
        SessionView s = due(Duration.ofMinutes(12).plusSeconds(10), 120);

        assertThat(job(15).remindBatch()).isEqualTo(1);

        SessionLimitEndingEvent e = published();
        assertThat(e.sessionId()).isEqualTo(s.getId());
        assertThat(e.userId()).isEqualTo(OWNER);
        assertThat(e.plate()).isEqualTo("ABC123");
        assertThat(e.siteId()).isEqualTo("site-1");
        assertThat(e.siteAddress()).isEqualTo("Torget 3");
        assertThat(e.zoneId()).isEqualTo("zone-1");
        assertThat(e.minutesLeft()).as("rounded up").isEqualTo(13);
        assertThat(e.limitAt()).isEqualTo(NOW.plus(Duration.ofMinutes(12).plusSeconds(10)).toEpochMilli());
        assertThat(e.timestamp()).isEqualTo(NOW.toEpochMilli());
        verify(notices).claim(s.getId(), NOW);
    }

    @Test
    void aTimedFreeParkingIsToldToo() {
        SessionView s = due(Duration.ofMinutes(5), 120);
        rules(s, ParkingMode.FREE_TIMED, 120, NOW.plus(Duration.ofMinutes(5)));

        assertThat(job(15).remindBatch()).isEqualTo(1);
        assertThat(published().minutesLeft()).isEqualTo(5);
    }

    @Test
    void saysAtLeastOneMinuteLeft() {
        due(Duration.ofSeconds(5), 120);

        job(15).remindBatch();

        assertThat(published().minutesLeft()).isEqualTo(1);
    }

    @Test
    void doesNothingWhileTheLimitIsFarAway() {
        due(Duration.ofMinutes(16), 120);

        assertThat(job(15).remindBatch()).isZero();

        verify(notices, never()).claim(any(), any());
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void doesNotClaimAParkingWithoutALimitNowBecauseOneMayStartToApplyLater() {
        SessionView s = due(Duration.ofMinutes(5), 120);
        rules(s, ParkingMode.PAID, null, null);

        assertThat(job(15).remindBatch()).isZero();

        verify(notices, never()).claim(any(), any());
    }

    @Test
    void doesNotAnnounceOrClaimAParkingThatNeedsAPermitOrIsBanned() {
        SessionView s = due(Duration.ofMinutes(5), 120);
        rules(s, ParkingMode.PERMIT_MISSING, null, null);

        assertThat(job(15).remindBatch()).isZero();
        rules(s, ParkingMode.PROHIBITED, null, null);
        assertThat(job(15).remindBatch()).isZero();

        verify(notices, never()).claim(any(), any());
    }

    @Test
    void aLimitNoLongerThanTheWindowIsClaimedWithoutAnEvent() {
        SessionView s = due(Duration.ofMinutes(5), 15);

        assertThat(job(15).remindBatch()).isZero();

        verify(notices).claim(s.getId(), NOW);
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void aLimitThatHasPassedIsClaimedWithoutAnEvent() {
        SessionView s = due(Duration.ofMinutes(-3), 120);

        assertThat(job(15).remindBatch()).isZero();

        verify(notices).claim(s.getId(), NOW);
        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void doesNotClaimWhenNobodyHasRegisteredThePlateAnyMore() {
        due(Duration.ofMinutes(5), 120);
        when(owners.ownerOf(anyString(), anyString())).thenReturn(Optional.empty());

        assertThat(job(15).remindBatch()).isZero();

        verify(notices, never()).claim(any(), any());
    }

    @Test
    void doesNotPublishWhenAnotherInstanceHasClaimedIt() {
        due(Duration.ofMinutes(5), 120);
        when(notices.claim(any(), any())).thenReturn(0);

        assertThat(job(15).remindBatch()).isZero();

        verify(outbox, never()).enqueue(anyString(), any(UUID.class), anyString(), anyString(), any());
    }

    @Test
    void aFailureOnOneParkingDoesNotStopTheOthers() {
        SessionView broken = session("BAD111", NOW.minus(Duration.ofMinutes(100)));
        SessionView fine = session("GOOD22", NOW.minus(Duration.ofMinutes(100)));
        when(sessions.findUnannounced(any(), any(), any(Pageable.class))).thenReturn(List.of(broken, fine));
        when(statuses.ruleStatusOf(eq("SE"), eq("BAD111"), any(ActiveSession.class), eq(NOW))).thenThrow(new IllegalStateException("rules unavailable"));
        rules(fine, ParkingMode.PAID, 120, NOW.plus(Duration.ofMinutes(5)));

        assertThat(job(15).remindBatch()).isEqualTo(1);
    }

    @Test
    void isOffWithZeroMinutes() {
        due(Duration.ofMinutes(5), 120);

        assertThat(job(0).remindBatch()).isZero();

        verify(sessions, never()).findUnannounced(any(), any(), any(Pageable.class));
        verify(notices, never()).purgeOlderThan(any());
    }

    @Test
    void walksEveryPageInOrderOfStart() {
        List<SessionView> first = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            first.add(session("P" + i, NOW.minus(Duration.ofHours(10)).plusSeconds(i)));
        }
        SessionView last = first.get(199);
        SessionView onTheSecondPage = session("LATE01", NOW.minus(Duration.ofHours(1)));
        when(sessions.findUnannounced(eq(Instant.EPOCH), any(), any(Pageable.class))).thenReturn(first);
        when(sessions.findUnannounced(eq(last.getStartedAt()), eq(last.getId()), any(Pageable.class))).thenReturn(List.of(onTheSecondPage));
        for (SessionView s : first) {
            rules(s, ParkingMode.PAID, 120, NOW.plus(Duration.ofHours(1)));
        }
        rules(onTheSecondPage, ParkingMode.PAID, 120, NOW.plus(Duration.ofMinutes(4)));

        assertThat(job(15).remindBatch()).isEqualTo(1);

        verify(sessions, times(2)).findUnannounced(any(), any(), any(Pageable.class));
        assertThat(published().plate()).isEqualTo("LATE01");
    }

    @Test
    void purgesTheOldClaimsOnEverySweep() {
        job(15).remindBatch();

        verify(notices).purgeOlderThan(NOW.minus(Duration.ofDays(14)));
    }
}
