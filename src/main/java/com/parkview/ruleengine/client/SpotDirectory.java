package com.parkview.ruleengine.client;

import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.domain.value.SpotRef;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port: the polygon spots of a site (owned by parking-mapping-service), in a zone or not (ADR 0009). Today a read of
 * {@code parking_spots}. A spot is either a legacy spot, polygon in raw camera pixels, or drawn on a camera view, polygon in
 * the pixel space of that view's corrected image. The two sets never overlap.
 */
public interface SpotDirectory {

    /** The legacy spots of a site: those drawn on no camera view, with their {@code coordinates}. */
    List<ParkingSpot> polygonSpotsOf(String siteId);

    /**
     * The spots of a camera view of the site, {@link ParkingSpot#polygon()} being their {@code image_polygon}.
     * Empty when the view has none, and in a database that has no camera views yet.
     */
    List<ParkingSpot> polygonSpotsOfView(String siteId, UUID viewId);

    /** The label of a spot of either kind. */
    Optional<String> spotNumberOf(UUID spotId);

    /** Where a spot is (site, zone) and its label; empty when the spot is not known. Used to tie a permit to a spot. */
    Optional<SpotRef> spotOf(UUID spotId);
}
