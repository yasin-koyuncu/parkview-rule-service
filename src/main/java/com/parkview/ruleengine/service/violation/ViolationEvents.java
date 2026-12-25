package com.parkview.ruleengine.service.violation;

import com.parkview.platform.outbox.OutboxService;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ResolutionReason;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.dto.event.ViolationCreatedEvent;
import com.parkview.ruleengine.dto.event.ViolationGraceEndingEvent;
import com.parkview.ruleengine.dto.event.ViolationResolvedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * The violation events of the catalogue ({@code violation.created}, {@code violation.grace.ending}, {@code violation.resolved}): the payload of each and the event
 * type it goes out with. They are written to the outbox in the transaction of the change ({@link OutboxService}) and published by the
 * relay; all events of one violation share the aggregate id, so they go out in the order they were written.
 */
@Component
@RequiredArgsConstructor
class ViolationEvents {

    /** Aggregate type of the events of a violation in the outbox: they are published in the order they were written. */
    static final String AGGREGATE_VIOLATION = "violation";

    private final OutboxService outbox;
    private final ZoneDirectory zones;
    private final SiteDirectory sites;

    /** {@code zoneAddress} is null for a spot without a zone; {@code siteAddress} is the address of the site (ADR 0009). */
    void created(Violation violation, ParkingSpot spot, String cameraId, int graceMinutes, Instant at) {
        String zoneAddress = spot.zoneId() == null ? null : zones.addressOf(spot.zoneId()).orElse(null);
        outbox.enqueue(AGGREGATE_VIOLATION, violation.getId(), RuleEvents.VIOLATION_TOPIC,
                RuleEvents.VIOLATION_CREATED, new ViolationCreatedEvent(violation.getId(), violation.getPlate(), violation.getCountry(), spot.zoneId(),
                        zoneAddress, spot.siteId(), sites.addressOf(spot.siteId()).orElse(null), cameraId, violation.getUserId(),
                        spot.id(), spot.spotNumber(), violation.getViolationType(), graceMinutes, at.toEpochMilli(),
                        violation.getSessionId()));
    }

    /** The reminder before the grace ends (ADR 0026 D9); {@code now} is the moment it was claimed. */
    void graceEnding(Violation violation, Instant now) {
        String zoneAddress = violation.getZoneId() == null ? null : zones.addressOf(violation.getZoneId()).orElse(null);
        long secondsLeft = Math.max(0, violation.getGraceUntil().getEpochSecond() - now.getEpochSecond());
        int minutesLeft = (int) Math.max(1, (secondsLeft + 59) / 60);
        outbox.enqueue(AGGREGATE_VIOLATION, violation.getId(), RuleEvents.VIOLATION_TOPIC,
                RuleEvents.VIOLATION_GRACE_ENDING, new ViolationGraceEndingEvent(violation.getId(), violation.getPlate(), violation.getCountry(),
                        violation.getZoneId(), zoneAddress, violation.getSiteId(), sites.addressOf(violation.getSiteId()).orElse(null),
                        violation.getUserId(), violation.getSpotId(), violation.getViolationType(), violation.getGraceUntil().toEpochMilli(),
                        minutesLeft, now.toEpochMilli(), violation.getSessionId()));
    }

    void resolved(Violation violation, ResolutionReason reason, Instant at, boolean stillViolating) {
        outbox.enqueue(AGGREGATE_VIOLATION, violation.getId(), RuleEvents.VIOLATION_TOPIC,
                RuleEvents.VIOLATION_RESOLVED, new ViolationResolvedEvent(violation.getId(),
                        violation.getPlate(), violation.getCountry(), violation.getZoneId(), violation.getSiteId(), reason, at, stillViolating));
    }
}
