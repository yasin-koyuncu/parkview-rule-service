package com.parkview.ruleengine.domain.value;

/**
 * Where a spot is and what it is called, as the mapping service publishes it: the site it belongs to, its zone (null for a spot outside the zones of
 * the site) and its number, the label drivers and operators know it by.
 */
public record SpotRef(String siteId, String zoneId, String spotNumber) {
}
