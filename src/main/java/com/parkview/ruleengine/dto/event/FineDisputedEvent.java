package com.parkview.ruleengine.dto.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Published: {@code fine.disputed} on topic {@code parkview.violation}, once when a dispute is opened. No message text.
 *
 * @param country registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); always set
 * @param zoneId  null for a fine at a spot without a zone (ADR 0009)
 * @param siteId  always set
 * @param channel {@code driver | operator}
 */
public record FineDisputedEvent(
        UUID disputeId,
        UUID fineId,
        String plate,
        String country,
        String zoneId,
        String siteId,
        String channel,
        Instant occurredAt
) {
}
