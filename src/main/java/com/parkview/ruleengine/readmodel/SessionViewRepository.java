package com.parkview.ruleengine.readmodel;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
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

    /**
     * The running parkings of a plate a driver has registered whose notice before the longest stay has not been claimed yet, in the order
     * (start, id), the ones after {@code (afterStart, afterId)}: the sweep walks them page by page (ADR 0036). A parking of a plate nobody has registered
     * is not looked at, so a driver who registers it later is still told if the window is still open.
     */
    @Query("""
            select s from SessionView s
            where s.endedAt is null and s.voidedAt is null
              and (s.startedAt > :afterStart or (s.startedAt = :afterStart and s.id > :afterId))
              and not exists (select 1 from SessionLimitNotice n where n.sessionId = s.id)
              and exists (select 1 from PlateOwnerView o where o.country = s.country and o.plate = s.plate)
            order by s.startedAt, s.id""")
    List<SessionView> findUnannounced(@Param("afterStart") Instant afterStart, @Param("afterId") UUID afterId, Pageable page);
}
