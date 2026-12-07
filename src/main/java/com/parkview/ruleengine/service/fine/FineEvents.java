package com.parkview.ruleengine.service.fine;

import com.parkview.ruleengine.client.PlateOwnerDirectory;
import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.domain.Dispute;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.PaidMethod;
import com.parkview.ruleengine.dto.event.FineDisputeDecidedEvent;
import com.parkview.ruleengine.dto.event.FineDisputedEvent;
import com.parkview.ruleengine.dto.event.FineIssuedEvent;
import com.parkview.ruleengine.dto.event.FinePaidEvent;
import com.parkview.ruleengine.dto.event.FineVoidedEvent;
import com.parkview.platform.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * The fine events of the catalogue ({@code fine.issued}, {@code fine.paid}, {@code fine.voided}, {@code fine.disputed},
 * {@code fine.dispute.decided}): the payload of each and the event type it goes out with. They are written to the outbox
 * in the transaction of the change ({@link OutboxService}) and published by the relay; all events of one fine share the
 * aggregate id, so they go out in order. Free text (void reason, dispute message, decision note) never becomes part of an event.
 */
@Component
@RequiredArgsConstructor
class FineEvents {

    /** Aggregate type of the events of a fine in the outbox: they are published in the order they were written. */
    static final String AGGREGATE_FINE = "fine";

    private final OutboxService outbox;
    private final ZoneDirectory zones;
    private final SiteDirectory sites;
    private final PlateOwnerDirectory plateOwners;

    /** {@code zoneAddress} is null for a fine without a zone; {@code siteAddress} is the address of the site (ADR 0009). */
    void issued(Fine fine, Violation violation, UUID owner, Instant at) {
        String zoneAddress = fine.getZoneId() == null ? null : zones.addressOf(fine.getZoneId()).orElse(null);
        publish(fine.getId(), RuleEvents.FINE_ISSUED,
                new FineIssuedEvent(fine.getId(), violation.getId(), fine.getPlate(), fine.getCountry(), owner, fine.getZoneId(), zoneAddress,
                        fine.getSiteId(), sites.addressOf(fine.getSiteId()).orElse(null), fine.getAmount(), fine.getCurrency(), at.toEpochMilli(),
                        violation.getViolationType(), fine.getSessionId()));
    }

    void paid(Fine fine, PaidMethod method, Instant at) {
        publish(fine.getId(), RuleEvents.FINE_PAID,
                new FinePaidEvent(fine.getId(), fine.getPlate(), fine.getCountry(), fine.getZoneId(), fine.getSiteId(), fine.getAmount(),
                        fine.getCurrency(), method.wire(), at));
    }

    void voided(Fine fine, Instant at) {
        publish(fine.getId(), RuleEvents.FINE_VOIDED,
                new FineVoidedEvent(fine.getId(), fine.getPlate(), fine.getCountry(), fine.getZoneId(), fine.getSiteId(), at));
    }

    void disputed(Dispute dispute, Instant at) {
        publish(dispute.getFineId(), RuleEvents.FINE_DISPUTED,
                new FineDisputedEvent(dispute.getId(), dispute.getFineId(), dispute.getPlate(), dispute.getCountry(), dispute.getZoneId(),
                        dispute.getSiteId(), dispute.getChannel().wire(), at));
    }

    /** {@code userId} is the owner of the plate when known: the fine's own owner, else whoever has registered the plate now. */
    void disputeDecided(Dispute dispute, Fine fine, Instant at) {
        UUID owner = fine.getUserId() != null ? fine.getUserId() : plateOwners.ownerOf(fine.getCountry(), fine.getPlate()).orElse(null);
        publish(dispute.getFineId(), RuleEvents.FINE_DISPUTE_DECIDED,
                new FineDisputeDecidedEvent(dispute.getId(), dispute.getFineId(), dispute.getPlate(), dispute.getCountry(), dispute.getZoneId(),
                        dispute.getSiteId(), owner, dispute.getStatus().wire(), at, dispute.getDecisionNote()));
    }

    private void publish(UUID fineId, String eventType, Object payload) {
        outbox.enqueue(AGGREGATE_FINE, fineId, RuleEvents.VIOLATION_TOPIC, eventType, payload);
    }
}
