package com.parkview.ruleengine.service.violation;

import com.parkview.platform.outbox.OutboxService;
import com.parkview.ruleengine.client.PlateOwnerDirectory;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.event.PermitExpiringEvent;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.repository.PlatePermitRepository;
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
 * The notice before a permit ends (ADR 0035): one {@code permit.expiring} event when a permit has {@code permit-expiry-soon-days} left (7 by default) and
 * one when it has {@code permit-expiry-urgent-hours} left (24), so the driver can have it renewed while there is still time. The second notice is
 * checked first, and it closes the first: a permit found for the first time with a few hours left gets one notice, not two.
 *
 * <p>Left unannounced on purpose, and claimed so that the sweep does not look at it again: a permit that was never valid for longer than the window
 * (a driver who has just been given three days is not warned that it ends in less than seven), and one that another permit of the same plate, type and
 * place takes over from (the renewal was granted ahead of time). A permit whose plate nobody has registered is not looked at at all, so a driver who
 * registers it later is still told if the window is still open.
 *
 * <p>Safe on several instances and across restarts: a permit is claimed with a guarded update in the same transaction that writes the event to the
 * outbox, so the event goes out exactly once. Off with {@code permit-expiry-soon-days=0} and {@code permit-expiry-urgent-hours=0}, each for its own
 * notice.
 */
@Slf4j
@Component
public class PermitExpiryReminderJob {

    /** At most this many permits per notice per sweep; the next sweep takes the rest. */
    private static final int BATCH = 100;
    private static final String AGGREGATE_PERMIT = "permit";

    private final PlatePermitRepository permits;
    private final PlateOwnerDirectory owners;
    private final SiteDirectory sites;
    private final OutboxService outbox;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final Duration soon;
    private final Duration urgent;

    PermitExpiryReminderJob(PlatePermitRepository permits, PlateOwnerDirectory owners, SiteDirectory sites, OutboxService outbox, Clock clock,
                            TransactionTemplate tx,
                            @Value("${parkview.rule-engine.permit-expiry-soon-days:7}") int soonDays,
                            @Value("${parkview.rule-engine.permit-expiry-urgent-hours:24}") int urgentHours) {
        this.permits = permits;
        this.owners = owners;
        this.sites = sites;
        this.outbox = outbox;
        this.clock = clock;
        this.tx = tx;
        this.soon = Duration.ofDays(Math.max(0, soonDays));
        this.urgent = Duration.ofHours(Math.max(0, urgentHours));
    }

    @Scheduled(fixedDelayString = "${parkview.rule-engine.permit-expiry-sweep-ms:600000}")
    public void remindEndingPermits() {
        int sent = remindBatch();
        if (sent > 0) {
            log.info("Permit expiry sweep: {} notices published", sent);
        }
    }

    /** One sweep; returns how many notices this call published. */
    int remindBatch() {
        Instant now = clock.instant();
        int sent = 0;
        if (!urgent.isZero()) {
            sent += sweep(PermitExpiringEvent.URGENT, now, urgent,
                    permits.findDueForUrgentNotice(now, now.plus(urgent), PageRequest.of(0, BATCH)));
        }
        if (!soon.isZero()) {
            sent += sweep(PermitExpiringEvent.SOON, now, soon,
                    permits.findDueForSoonNotice(now, now.plus(soon), PageRequest.of(0, BATCH)));
        }
        return sent;
    }

    private int sweep(String stage, Instant now, Duration window, List<PlatePermit> due) {
        int sent = 0;
        for (PlatePermit permit : due) {
            try {
                Boolean published = tx.execute(status -> handle(stage, now, window, permit));
                if (Boolean.TRUE.equals(published)) {
                    sent++;
                }
            } catch (RuntimeException e) {
                // the claim rolled back with the event: the next sweep tries this permit again (while it has not ended)
                log.error("Could not publish the expiry notice of permit {}; it is retried on the next sweep", permit.getId(), e);
            }
        }
        return sent;
    }

    private boolean handle(String stage, Instant now, Duration window, PlatePermit permit) {
        Optional<UUID> owner = owners.ownerOf(permit.getCountry(), permit.getPlate());
        if (owner.isEmpty()) {
            return false;                                  // registered by nobody any more: not claimed, looked at again
        }
        if (claim(stage, permit.getId(), now) == 0) {
            return false;                                  // another instance has it
        }
        boolean longEnough = Duration.between(permit.getValidFrom(), permit.getValidTo()).compareTo(window) > 0;
        if (!longEnough || permits.countTakingOver(permit.getId()) > 0) {
            return false;                                  // claimed, and left unannounced on purpose
        }
        long secondsLeft = Math.max(0, permit.getValidTo().getEpochSecond() - now.getEpochSecond());
        int hoursLeft = (int) Math.max(1, (secondsLeft + 3599) / 3600);
        String siteId = permit.getSiteId();
        outbox.enqueue(AGGREGATE_PERMIT, permit.getId(), RuleEvents.VIOLATION_TOPIC, RuleEvents.PERMIT_EXPIRING,
                new PermitExpiringEvent(permit.getId(), permit.getPlate(), permit.getCountry(), permit.getPermitType(), siteId,
                        siteId == null ? null : sites.addressOf(siteId).orElse(null), permit.getZoneId(), owner.get(),
                        permit.getValidTo().toEpochMilli(), hoursLeft, stage, now.toEpochMilli()));
        return true;
    }

    private int claim(String stage, UUID id, Instant now) {
        return PermitExpiringEvent.URGENT.equals(stage) ? permits.claimUrgentNotice(id, now) : permits.claimSoonNotice(id, now);
    }
}
