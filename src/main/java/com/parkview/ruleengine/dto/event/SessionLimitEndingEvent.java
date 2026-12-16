package com.parkview.ruleengine.dto.event;

import java.util.UUID;

/**
 * Published: {@code session.limit.ending} on topic {@code parkview.violation} (ADR 0036), once per parking session, shortly before its longest stay is
 * reached: the driver can still move the car or end the parking in time. Sent only for the parking of a plate a driver has registered, and only while
 * the stay is still within the limit.
 *
 * @param sessionId   the parking session
 * @param plate       normalised plate
 * @param country     registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9)
 * @param siteId      the site of the parking; always set
 * @param siteAddress street address of the site, null when it has none
 * @param zoneId      the zone of the parking, null for a parking at a place without a zone (ADR 0009)
 * @param userId      the registered owner of the plate
 * @param limitAt     when the longest stay is reached, epoch milliseconds
 * @param minutesLeft whole minutes left at {@code timestamp}, rounded up, at least 1
 * @param timestamp   when the notice was claimed, epoch milliseconds
 */
public record SessionLimitEndingEvent(
        UUID sessionId,
        String plate,
        String country,
        String siteId,
        String siteAddress,
        String zoneId,
        UUID userId,
        long limitAt,
        int minutesLeft,
        long timestamp
) {
}
