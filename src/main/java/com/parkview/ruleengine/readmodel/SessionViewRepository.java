package com.parkview.ruleengine.readmodel;

import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only access to {@link SessionView}; deliberately not a CrudRepository, so there is no save or delete.
 *
 * <p>A session is matched on the plate with its country (ADR 0025 D9), on the site, and on the zone as well when the spot has one. A spot without a zone matches the
 * sessions of the plate anywhere at its site, never one of another site.
 */
@Transactional(readOnly = true)
public interface SessionViewRepository extends Repository<SessionView, UUID> {

    /**
     * The most recently started session of the plate in the zone of the site that has neither ended nor been voided (an
     * operator voided it: it never happened, so it cannot be overstayed).
     */
    Optional<SessionView> findFirstByCountryAndPlateAndSiteIdAndZoneIdAndEndedAtIsNullAndVoidedAtIsNullOrderByStartedAtDesc(
            String country, String plate, String siteId, String zoneId);

    /** Same, anywhere at the site (a spot without a zone). */
    Optional<SessionView> findFirstByCountryAndPlateAndSiteIdAndEndedAtIsNullAndVoidedAtIsNullOrderByStartedAtDesc(String country, String plate,
                                                                                                                  String siteId);

    /** Every session of the plate that has neither ended nor been voided, most recently started first. */
    List<SessionView> findByCountryAndPlateAndEndedAtIsNullAndVoidedAtIsNullOrderByStartedAtDesc(String country, String plate);
}
