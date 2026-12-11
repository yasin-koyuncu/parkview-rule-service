package com.parkview.ruleengine.dto.event;

import com.parkview.ruleengine.domain.type.ViolationType;

import java.util.UUID;

/**
 * Published: {@code violation.grace.ending} on topic {@code parkview.violation} (ADR 0026 D9), once per violation, shortly before its grace period
 * ends: the driver can still put it right. Sent only while the car is demonstrably still there and no fine has been issued.
 *
 * @param country      registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9)
 * @param zoneId       the zone of the spot, null for a spot without a zone (ADR 0009)
 * @param zoneAddress  street address of the zone, null without a zone or when it has none
 * @param siteId       the site of the spot; always set
 * @param siteAddress  street address of the site, null when it has none
 * @param userId       the registered owner of the plate when known, else null
 * @param graceEndsAt  when the grace period ends and a fine is issued if nothing is corrected, epoch milliseconds
 * @param minutesLeft  whole minutes left at {@code timestamp}, rounded up, at least 1
 * @param timestamp    when the reminder was claimed, epoch milliseconds
 * @param sessionId    the parking session that was active when the violation was detected, null when there was none
 */
public record ViolationGraceEndingEvent(
        UUID violationId,
        String plate,
        String country,
        String zoneId,
        String zoneAddress,
        String siteId,
        String siteAddress,
        UUID userId,
        UUID spotId,
        ViolationType violationType,
        long graceEndsAt,
        int minutesLeft,
        long timestamp,
        UUID sessionId
) {
}
