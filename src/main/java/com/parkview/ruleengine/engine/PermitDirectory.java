package com.parkview.ruleengine.engine;

import com.parkview.platform.domain.Place;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * Port of the engine: the permits a plate holds. A plate is a country and a plate text (ADR 0025 D9): a permit of {@code SE} + {@code ABC123}
 * does not cover {@code NO} + {@code ABC123}. Implemented by the permit service, so the engine does not depend on the service layer.
 */
public interface PermitDirectory {

    /**
     * True when the plate of the country holds a valid permit of every given type (case-insensitive) that covers the place at {@code at}: a permit
     * for every site, for the site, or (a place in a zone) for the zone. A place without a zone is covered by permits of its site
     * only (a permit for a zone does not cover it).
     */
    default boolean holdsAll(String country, String normalizedPlate, Place place, Collection<String> permitTypes, Instant at) {
        return holdsAll(country, normalizedPlate, place, null, permitTypes, at);
    }

    /**
     * Same for a spot. A permit tied to a spot (reserved parking) covers that spot and no other; a permit tied to no spot covers the spot
     * as before. With {@code spotId == null} (the spot is not known, as for a parking status, which is per session and not per spot) only
     * permits tied to no spot count.
     */
    boolean holdsAll(String country, String normalizedPlate, Place place, UUID spotId, Collection<String> permitTypes, Instant at);

    /**
     * True when the spot is reserved at {@code at} and not for this plate: a permit tied to the spot is in force and none of those is of the
     * plate of the country. A permit for the zone, the site or every site does not open a reserved spot.
     */
    boolean reservedForOthers(String country, String normalizedPlate, UUID spotId, Instant at);
}
