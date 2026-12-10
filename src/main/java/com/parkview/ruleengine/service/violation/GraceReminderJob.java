package com.parkview.ruleengine.service.violation;

import com.parkview.ruleengine.config.RuleEngineProperties;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.repository.ViolationRepository;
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
import java.util.UUID;

/**
 * The reminder before a grace period ends (ADR 0026 D9): for an open violation whose grace ends within {@code grace-reminder-minutes} and whose car
 * is still seen, one {@code violation.grace.ending} event, so the driver gets "N minutes left to move the car" while there is still time.
 *
 * <p>Safe on several instances and across restarts: each violation is claimed with a guarded update ({@code reminded_at is null}) in the same
 * transaction that writes the event to the outbox, so the event goes out exactly once, and a violation whose claim failed is claimed again by the next
 * sweep. A violation that was fined, resolved or whose grace has already passed is never reminded (the update's predicate says so). Off with
 * {@code parkview.rule-engine.grace-reminder-minutes=0}. A reminder is not a promise: the fine sweep does not wait for it.
 */
@Slf4j
@Component
public class GraceReminderJob {

    /** At most this many reminders per sweep; the next sweep takes the rest. */
    private static final int BATCH = 100;

    private final ViolationRepository violations;
    private final ViolationEvents events;
    private final RuleEngineProperties properties;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final int reminderMinutes;

    GraceReminderJob(ViolationRepository violations, ViolationEvents events, RuleEngineProperties properties, Clock clock, TransactionTemplate tx,
                     @Value("${parkview.rule-engine.grace-reminder-minutes:2}") int reminderMinutes) {
        this.violations = violations;
        this.events = events;
        this.properties = properties;
        this.clock = clock;
        this.tx = tx;
        this.reminderMinutes = reminderMinutes;
    }

    @Scheduled(fixedDelayString = "${parkview.rule-engine.grace-reminder-sweep-ms:15000}")
    public void remindEndingGrace() {
        int reminded = remindBatch();
        if (reminded > 0) {
            log.info("Grace reminder sweep: {} reminders published", reminded);
        }
    }

    /** One sweep; returns how many reminders this call published. */
    int remindBatch() {
        if (reminderMinutes <= 0) {
            return 0;
        }
        Instant now = clock.instant();
        Instant until = now.plus(Duration.ofMinutes(reminderMinutes));
        Instant seenSince = now.minus(properties.fineFreshness());
        List<UUID> due = violations.findDueForReminder(now, until, seenSince, PageRequest.of(0, BATCH));
        int reminded = 0;
        for (UUID id : due) {
            try {
                Boolean sent = tx.execute(status -> remindOne(id, now));
                if (Boolean.TRUE.equals(sent)) {
                    reminded++;
                }
            } catch (RuntimeException e) {
                // the claim rolled back with the event: the next sweep tries this violation again (while its grace has not ended)
                log.error("Could not publish the grace reminder of violation {}; it is retried on the next sweep", id, e);
            }
        }
        return reminded;
    }

    private boolean remindOne(UUID id, Instant now) {
        if (violations.markReminded(id, now) == 0) {
            return false;
        }
        Violation violation = violations.findById(id).orElseThrow();
        events.graceEnding(violation, now);
        return true;
    }
}
