package com.parkview.ruleengine.dto.event;

import com.parkview.ruleengine.domain.type.ResolutionReason;

import java.time.Instant;
import java.util.UUID;

/**
 * Published: {@code violation.resolved} on topic {@code parkview.violation}.
 *
 * @param country registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); always set
 * @param zoneId null for a violation at a spot without a zone (ADR 0009)
 * @param siteId always set
 * @param stillViolating true when the same observation showed the car still breaking a rule (another spot or another type): this violation is over,
 *         what the driver was warned about is not
 */
public record ViolationResolvedEvent(
        UUID violationId,
        String plate,
        String country,
        String zoneId,
        String siteId,
        ResolutionReason reason,
        Instant occurredAt,
        boolean stillViolating
) {
}
