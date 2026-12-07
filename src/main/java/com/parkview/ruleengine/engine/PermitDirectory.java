package com.parkview.ruleengine.engine;

import com.parkview.platform.domain.Place;

import java.time.Instant;
import java.util.Collection;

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
    boolean holdsAll(String country, String normalizedPlate, Place place, Collection<String> permitTypes, Instant at);
}
