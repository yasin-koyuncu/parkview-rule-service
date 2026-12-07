package com.parkview.ruleengine.dto.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Published: {@code fine.voided} on topic {@code parkview.violation}, once when an operator voids a fine. No free text, no actor.
 *
 * @param country registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); always set
 * @param zoneId null for a fine at a spot without a zone (ADR 0009)
 * @param siteId always set
 */
public record FineVoidedEvent(
        UUID fineId,
        String plate,
        String country,
        String zoneId,
        String siteId,
        Instant occurredAt
) {
}
