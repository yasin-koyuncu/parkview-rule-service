package com.parkview.ruleengine.repository;

import com.parkview.ruleengine.domain.PlatePermit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PlatePermitRepository extends JpaRepository<PlatePermit, UUID>, JpaSpecificationExecutor<PlatePermit> {

    /** The spot id to ask with when the spot is not known: it matches no permit, so only permits tied to no spot count. */
    UUID NO_SPOT = new UUID(0L, 0L);

    /** The permits of one plate that have not ended at {@code now} (valid now or in the future), oldest start first. */
    @Query("""
            select p from PlatePermit p
            where p.country = :country and p.plate = :plate and (p.validTo is null or p.validTo > :now)
            order by p.validFrom, p.id
            """)
    List<PlatePermit> currentOf(String country, String plate, Instant now);

    /**
     * How many of the given (lower-case) permit types the plate of the country holds in a zone of a site: a permit of the type
     * (case-insensitive) for every site, for the whole site, or for the zone, valid at {@code at}. A permit tied to a spot (reserved parking) counts only
     * for that spot: {@code spotId} is the spot asked about, {@link #NO_SPOT} when it is not known (then only permits tied to no spot count).
     */
    @Query("""
            select count(distinct lower(p.permitType)) from PlatePermit p
            where p.country = :country and p.plate = :plate and lower(p.permitType) in :permitTypes
              and (p.siteId is null or p.siteId = :siteId)
              and (p.zoneId is null or p.zoneId = :zoneId)
              and (p.spotId is null or p.spotId = :spotId)
              and p.validFrom <= :at and (p.validTo is null or p.validTo > :at)
            """)
    long countHeldTypes(String country, String plate, Collection<String> permitTypes, String siteId, String zoneId, UUID spotId, Instant at);

    /**
     * Same at a spot without a zone: a permit for every site or for the whole site; a permit for a zone does not cover the
     * parts of the site outside its zones.
     */
    @Query("""
            select count(distinct lower(p.permitType)) from PlatePermit p
            where p.country = :country and p.plate = :plate and lower(p.permitType) in :permitTypes
              and (p.siteId is null or p.siteId = :siteId) and p.zoneId is null
              and (p.spotId is null or p.spotId = :spotId)
              and p.validFrom <= :at and (p.validTo is null or p.validTo > :at)
            """)
    long countHeldTypesAtSite(String country, String plate, Collection<String> permitTypes, String siteId, UUID spotId, Instant at);
}
