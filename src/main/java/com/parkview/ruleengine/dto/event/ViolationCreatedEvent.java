package com.parkview.ruleengine.dto.event;

import com.parkview.ruleengine.domain.type.ViolationType;

import java.util.UUID;

/**
 * Published: {@code violation.created} on topic {@code parkview.violation}.
 *
 * @param country      registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); always set, never the country of the site
 * @param zoneId      the zone of the spot, null for a spot without a zone (ADR 0009)
 * @param zoneAddress street address of the zone, null without a zone or when it has none
 * @param siteId      the site of the spot; always set
 * @param siteAddress street address of the site, null when it has none
 * @param sessionId   the parking session that was active at the place when the violation was detected, null when there was none
 */
public record ViolationCreatedEvent(
        UUID violationId,
        String plate,
        String country,
        String zoneId,
        String zoneAddress,
        String siteId,
        String siteAddress,
        String cameraId,
        UUID userId,
        UUID spotId,
        String spotNumber,
        ViolationType violationType,
        int graceMinutes,
        long timestamp,
        UUID sessionId
) {
}
