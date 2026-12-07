package com.parkview.ruleengine.dto.event;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.parkview.platform.domain.Place;
import jakarta.validation.constraints.AssertTrue;
import com.parkview.platform.security.Plates;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;

/**
 * Consumed: {@code session.ended} on topic {@code parkview.session}, published by session-service when a parking
 * session ends (the vehicle left, or an operator ended it). Only the fields rule-service needs are read; the others
 * (session id, cost, ...) are ignored. A session needs at least one of {@code siteId} and {@code zoneId}.
 *
 * @param plate      plate of the session
 * @param country    registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); optional, an absent value counts as
 *                   {@link Plates#DEFAULT_COUNTRY} ({@link #plateCountry()})
 * @param zoneId     zone of the session, null for a session at a place of the site without a zone (ADR 0009)
 * @param siteId     site of the session; null from a producer that predates sites, then the zone's site is used
 * @param endedAt    when the session ended; falls back to {@code occurredAt} when absent
 * @param occurredAt when the event was produced
 */
public record SessionEndedEvent(
        @NotBlank String plate,
        @Pattern(regexp = "^[A-Z]{2}$") String country,
        String zoneId,
        String siteId,
        Instant endedAt,
        Instant occurredAt
) {

    /** Same without a site and without a country, as published before ADR 0009. */
    public SessionEndedEvent(String plate, String zoneId, Instant endedAt, Instant occurredAt) {
        this(plate, null, zoneId, null, endedAt, occurredAt);
    }

    /** The registration country of the plate: the event's, and {@link Plates#DEFAULT_COUNTRY} when it names none (ADR 0025 D9). */
    public String plateCountry() {
        return country == null || country.isBlank() ? Plates.DEFAULT_COUNTRY : country;
    }

    /** When the vehicle was last known to be there: the end of the session, else the time of the event, else unknown (null). */
    public Instant endTime() {
        return endedAt != null ? endedAt : occurredAt;
    }

    /** Where the session was, as named by the event: blank ids are missing, the site may be missing (then the zone's is used). */
    public Place place() {
        return Place.of(siteId, zoneId);
    }

    /** The session must say where it was: its site, or a zone (whose site is then used). */
    @JsonIgnore
    @AssertTrue(message = "{validation.siteOrZone}")
    public boolean isPlaced() {
        return place().hasSite() || place().hasZone();
    }
}
