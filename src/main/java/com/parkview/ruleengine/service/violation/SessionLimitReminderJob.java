package com.parkview.ruleengine.service.violation;

import com.parkview.platform.outbox.OutboxService;
import com.parkview.ruleengine.client.ActiveSessionDirectory.ActiveSession;
import com.parkview.ruleengine.client.PlateOwnerDirectory;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.dto.event.SessionLimitEndingEvent;
import com.parkview.ruleengine.engine.ParkingMode;
import com.parkview.ruleengine.engine.ParkingStatus;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.readmodel.SessionView;
import com.parkview.ruleengine.readmodel.SessionViewRepository;
import com.parkview.ruleengine.repository.SessionLimitNoticeRepository;
import com.parkview.ruleengine.service.status.ParkingStatusService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The notice before the longest stay of a parking (ADR 0036): one {@code session.limit.ending} event when a running parking has
 * {@code session-limit-notice-minutes} left (15 by default) before it reaches the limit of its place, so the driver can move the car or end the
 * parking while there is still time. The limit is the one the driver app shows ({@link ParkingStatus#limitAt()}), from the same rules the violation
 * engine uses, at the moment of the sweep.
 *
 * <p>The limit depends on rules that change with the time of day, so every running parking of a registered plate is evaluated on each sweep (page by
 * page, in order of start); only those whose limit is reached within the window are announced. Left unannounced on purpose, and claimed so that the
 * sweep does not look at it again: a parking whose limit is no longer than the window (a driver who has just parked for ten minutes is not warned that
 * it ends within fifteen), and one whose limit has already passed (the violation path takes over). A parking without a limit, or one that is not
 * charged or timed by the place's rules (a permit, a ban), is not claimed: a limit may start to apply later in the day. A parking of a plate nobody has
 * registered is not looked at at all.
 *
 * <p>Safe on several instances and across restarts: a session is claimed with an insert that does nothing on conflict, in the same transaction that
 * writes the event to the outbox, so the event goes out exactly once. Off with {@code session-limit-notice-minutes=0}. The claims of old sessions are
 * purged on each sweep.
 */
@Slf4j
@Component
public class SessionLimitReminderJob {

    /** How many parkings are read per page; the sweep walks all pages. */
    private static final int PAGE = 200;
    /** A claim is kept this long; a parking is long over by then. */
    private static final Duration KEEP_CLAIMS = Duration.ofDays(14);
    private static final String AGGREGATE_SESSION = "session";

    private final SessionViewRepository sessions;
    private final SessionLimitNoticeRepository notices;
    private final ParkingStatusService statuses;
    private final PlateOwnerDirectory owners;
    private final SiteDirectory sites;
    private final OutboxService outbox;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final Duration window;

    SessionLimitReminderJob(SessionViewRepository sessions, SessionLimitNoticeRepository notices, ParkingStatusService statuses,
                            PlateOwnerDirectory owners, SiteDirectory sites, OutboxService outbox, Clock clock, TransactionTemplate tx,
                            @Value("${parkview.rule-engine.session-limit-notice-minutes:15}") int noticeMinutes) {
        this.sessions = sessions;
        this.notices = notices;
        this.statuses = statuses;
        this.owners = owners;
        this.sites = sites;
        this.outbox = outbox;
        this.clock = clock;
        this.tx = tx;
        this.window = Duration.ofMinutes(Math.max(0, noticeMinutes));
    }

    @Scheduled(fixedDelayString = "${parkview.rule-engine.session-limit-sweep-ms:60000}")
    public void remindEndingStays() {
        int sent = remindBatch();
        if (sent > 0) {
            log.info("Session limit sweep: {} notices published", sent);
        }
    }

    /** One sweep; returns how many notices this call published. */
    int remindBatch() {
        if (window.isZero()) {
            return 0;
        }
        Instant now = clock.instant();
        int sent = 0;
        Instant afterStart = Instant.EPOCH;
        UUID afterId = new UUID(0, 0);
        while (true) {
            List<SessionView> page = sessions.findUnannounced(afterStart, afterId, PageRequest.of(0, PAGE));
            for (SessionView session : page) {
                try {
                    Boolean published = tx.execute(status -> handle(session, now));
                    if (Boolean.TRUE.equals(published)) {
                        sent++;
                    }
                } catch (RuntimeException e) {
                    // the claim rolled back with the event: the next sweep tries this parking again (while it is within the window)
                    log.error("Could not publish the limit notice of session {}; it is retried on the next sweep", session.getId(), e);
                }
            }
            if (page.size() < PAGE) {
                break;
            }
            SessionView last = page.get(page.size() - 1);
            afterStart = last.getStartedAt();
            afterId = last.getId();
        }
        tx.executeWithoutResult(status -> notices.purgeOlderThan(now.minus(KEEP_CLAIMS)));
        return sent;
    }

    private boolean handle(SessionView session, Instant now) {
        ActiveSession active = new ActiveSession(session.getId(), session.getSiteId(), session.getZoneId(), session.getStartedAt());
        ParkingStatus status = statuses.ruleStatusOf(session.getCountry(), session.getPlate(), active, now);
        Instant limitAt = status.limitAt();
        boolean timed = status.mode() == ParkingMode.PAID || status.mode() == ParkingMode.FREE_TIMED;
        if (!timed || limitAt == null || status.maxMinutes() == null) {
            return false;                                  // no limit now (it may start to apply later): not claimed, looked at again
        }
        if (limitAt.isAfter(now.plus(window))) {
            return false;                                  // not within the window yet
        }
        Optional<UUID> owner = owners.ownerOf(session.getCountry(), session.getPlate());
        if (owner.isEmpty()) {
            return false;                                  // registered by nobody any more: not claimed, looked at again
        }
        if (notices.claim(session.getId(), now) == 0) {
            return false;                                  // another instance has it
        }
        boolean longEnough = Duration.ofMinutes(status.maxMinutes()).compareTo(window) > 0;
        if (!longEnough || limitAt.isBefore(now)) {
            return false;                                  // claimed, and left unannounced on purpose
        }
        long secondsLeft = Math.max(0, limitAt.getEpochSecond() - now.getEpochSecond());
        int minutesLeft = (int) Math.max(1, (secondsLeft + 59) / 60);
        String siteId = session.getSiteId();
        outbox.enqueue(AGGREGATE_SESSION, session.getId(), RuleEvents.VIOLATION_TOPIC, RuleEvents.SESSION_LIMIT_ENDING,
                new SessionLimitEndingEvent(session.getId(), session.getPlate(), session.getCountry(), siteId,
                        siteId == null ? null : sites.addressOf(siteId).orElse(null), session.getZoneId(), owner.get(),
                        limitAt.toEpochMilli(), minutesLeft, now.toEpochMilli()));
        return true;
    }
}
