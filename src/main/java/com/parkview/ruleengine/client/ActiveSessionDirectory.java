package com.parkview.ruleengine.client;

import com.parkview.platform.domain.Place;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Port: parking sessions owned by session-service. Today a read of {@code sessions}. */
public interface ActiveSessionDirectory {

    /**
     * Start of the active (not ended, not voided) session of the plate (with its country, ADR 0025 D9) at the site of {@code place}, in its zone when it has one
     * (a spot of a zone) and anywhere at the site when it has none (a spot without a zone); empty when there is none or the place
     * names no site.
     */
    Optional<Instant> startOfActiveSession(String country, String normalizedPlate, Place place);

    /** Id of that same active session (the one a new violation is linked to); empty when there is none. */
    Optional<UUID> idOfActiveSession(String country, String normalizedPlate, Place place);

    /** A running parking: who started it where and when. */
    record ActiveSession(UUID id, String siteId, String zoneId, Instant startedAt) {
    }

    /** Every active (not ended, not voided) session of the plate with its country, in any site, most recently started first. */
    List<ActiveSession> activeSessionsOf(String country, String normalizedPlate);
}
