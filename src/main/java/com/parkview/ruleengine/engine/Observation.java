package com.parkview.ruleengine.engine;

import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.domain.type.VehicleClass;
import com.parkview.ruleengine.domain.value.ZoneInfo;

import java.time.Instant;

/**
 * One vehicle observed in one spot. The spot names its site and, when it has one, its zone (ADR 0009).
 *
 * @param zone          master data of the place whose parameters apply: the spot's zone, or its site when it has no zone
 * @param spot          the spot the vehicle occupies
 * @param insideLines   whether the vehicle sits inside the spot's lines
 * @param plate         normalised plate (without a country prefix), null when unknown
 * @param plateCountry  the registration country of the plate, upper-case ISO 3166-1 alpha-2 (ADR 0025 D9): the country the event names, else
 *                      {@link Plates#DEFAULT_COUNTRY}. It is NOT the country of the zone or site the vehicle stands in, which only selects the
 *                      holiday calendar ({@code zone.country()}); the registry, the permits and the sessions are asked with this one
 * @param detectedClass body type reported by the detector, null when unknown
 * @param at            observation time
 */
public record Observation(ZoneInfo zone, ParkingSpot spot, boolean insideLines, String plate, String plateCountry,
                          VehicleClass detectedClass, Instant at) {
}
