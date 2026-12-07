package com.parkview.ruleengine.dto.event;

import com.parkview.ruleengine.domain.type.ViolationType;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Published: {@code fine.issued} on topic {@code parkview.violation} (formerly {@code violation.expired}).
 *
 * @param country       registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); always set
 * @param zoneId        null for a fine at a spot without a zone (ADR 0009)
 * @param zoneAddress   street address of the zone, null without a zone or when it has none
 * @param siteId        always set
 * @param siteAddress   street address of the site, null when it has none
 * @param currency      ISO 4217 code of the site's currency, the currency of {@code amount}
 * @param violationType type of the violation the fine was issued for (upper-case enum name)
 * @param sessionId     the parking session that was active when the violation was detected, null when there was none
 */
public record FineIssuedEvent(
        UUID fineId,
        UUID violationId,
        String plate,
        String country,
        UUID userId,
        String zoneId,
        String zoneAddress,
        String siteId,
        String siteAddress,
        BigDecimal amount,
        String currency,
        long timestamp,
        ViolationType violationType,
        UUID sessionId
) {
}
