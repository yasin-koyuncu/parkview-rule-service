package com.parkview.ruleengine.client;

import com.parkview.platform.domain.Place;

import java.util.Optional;

/** Port: the tariff of a place, owned by parking-mapping-service. Today a read of {@code v_zones} and {@code v_sites}. */
public interface TariffDirectory {

    /**
     * Price per started hour at the place: the zone's when it has a zone, otherwise the site's (ADR 0009). Empty means free (no price set) and
     * also an unknown place.
     */
    Optional<Integer> pricePerHourOf(Place place);
}
