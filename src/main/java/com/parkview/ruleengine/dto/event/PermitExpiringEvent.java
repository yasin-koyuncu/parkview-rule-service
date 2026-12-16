package com.parkview.ruleengine.dto.event;

import java.util.UUID;

/**
 * Published: {@code permit.expiring} on topic {@code parkview.violation} (ADR 0035), at most twice per permit: once when it has {@code soon} left
 * (7 days by default) and once when it has {@code urgent} left (24 hours). Sent only for a permit whose plate a driver has registered, and not for one
 * that another permit of the same plate, type and place takes over from.
 *
 * @param permitId    the permit that is about to end
 * @param plate       the plate, normalised
 * @param country     registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9)
 * @param permitType  the kind of permit as stored, for example {@code resident}
 * @param siteId      the site the permit is for, null for a permit valid at every site
 * @param siteAddress street address of the site, null without a site or when it has none
 * @param zoneId      the zone the permit is for, null for the whole site
 * @param userId      the driver who registered the plate; always set
 * @param validTo     when the permit ends, epoch milliseconds
 * @param hoursLeft   whole hours left at {@code timestamp}, rounded up, at least 1
 * @param stage       {@code SOON} or {@code URGENT}
 * @param timestamp   when the notice was claimed, epoch milliseconds
 */
public record PermitExpiringEvent(
        UUID permitId,
        String plate,
        String country,
        String permitType,
        String siteId,
        String siteAddress,
        String zoneId,
        UUID userId,
        long validTo,
        int hoursLeft,
        String stage,
        long timestamp
) {
    public static final String SOON = "SOON";
    public static final String URGENT = "URGENT";
}
