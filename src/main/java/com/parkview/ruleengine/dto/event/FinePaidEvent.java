package com.parkview.ruleengine.dto.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Published: {@code fine.paid} on topic {@code parkview.violation}, once when a fine goes from unpaid to paid
 * (online payment event or manual payment by an operator); a repeated payment publishes nothing. No free text, no actor.
 *
 * @param country registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); always set
 * @param zoneId null for a fine at a spot without a zone (ADR 0009)
 * @param siteId always set
 * @param currency ISO 4217 code, the currency of {@code amount} (the fine's)
 * @param method {@code online | cash | transfer | other}
 */
public record FinePaidEvent(
        UUID fineId,
        String plate,
        String country,
        String zoneId,
        String siteId,
        BigDecimal amount,
        String currency,
        String method,
        Instant occurredAt
) {
}
