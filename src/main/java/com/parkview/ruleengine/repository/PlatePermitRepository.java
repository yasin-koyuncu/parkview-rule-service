package com.parkview.ruleengine.repository;

import com.parkview.ruleengine.domain.PlatePermit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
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

    /**
     * The permits tied to the spot and valid at {@code at}, counted only when the plate of the country holds none of them: above zero means the
     * spot is reserved for others.
     */
    @Query("""
            select count(p) from PlatePermit p
            where p.spotId = :spotId and p.validFrom <= :at and (p.validTo is null or p.validTo > :at)
              and not exists (select 1 from PlatePermit q
                              where q.spotId = :spotId and q.country = :country and q.plate = :plate
                                and q.validFrom <= :at and (q.validTo is null or q.validTo > :at))
            """)
    long countReservationsOfOthers(String country, String plate, UUID spotId, Instant at);

    /**
     * Permits that run out within the window and whose first notice has not been claimed: started, not ended, ending at or before {@code until}, and
     * held by a plate some driver has registered (a permit nobody can be told about is not looked at, so a driver who registers the plate later is
     * still told). Soonest end first.
     */
    @Query("""
            select p from PlatePermit p
            where p.expirySoonSentAt is null and p.validFrom <= :now and p.validTo > :now and p.validTo <= :until
              and exists (select 1 from PlateOwnerView o where o.country = p.country and o.plate = p.plate)
            order by p.validTo, p.id
            """)
    List<PlatePermit> findDueForSoonNotice(Instant now, Instant until, Pageable limit);

    /** The same for the second notice. */
    @Query("""
            select p from PlatePermit p
            where p.expiryUrgentSentAt is null and p.validFrom <= :now and p.validTo > :now and p.validTo <= :until
              and exists (select 1 from PlateOwnerView o where o.country = p.country and o.plate = p.plate)
            order by p.validTo, p.id
            """)
    List<PlatePermit> findDueForUrgentNotice(Instant now, Instant until, Pageable limit);

    /**
     * Claims the first notice of one permit: the state is in the {@code where} clause, so of several instances exactly one gets 1 and publishes. Runs
     * in the transaction that writes the event.
     */
    @Modifying
    @Query("""
            update PlatePermit p set p.expirySoonSentAt = :at
            where p.id = :id and p.expirySoonSentAt is null and p.validTo > :at
            """)
    int claimSoonNotice(UUID id, Instant at);

    /** Claims the second notice; it also closes the first, which would be out of date after it. */
    @Modifying
    @Query("""
            update PlatePermit p set p.expiryUrgentSentAt = :at, p.expirySoonSentAt = coalesce(p.expirySoonSentAt, :at)
            where p.id = :id and p.expiryUrgentSentAt is null and p.validTo > :at
            """)
    int claimUrgentNotice(UUID id, Instant at);

    /**
     * How many other permits of the same plate and type cover the same place and are still valid when this one ends (a renewal granted ahead of time):
     * the driver is not told that the permit ends when another one takes over.
     */
    @Query("""
            select count(q) from PlatePermit q, PlatePermit p
            where p.id = :id and q.id <> p.id and q.country = p.country and q.plate = p.plate and lower(q.permitType) = lower(p.permitType)
              and (q.siteId is null or q.siteId = p.siteId) and (q.zoneId is null or q.zoneId = p.zoneId) and (q.spotId is null or q.spotId = p.spotId)
              and q.validFrom <= p.validTo and (q.validTo is null or q.validTo > p.validTo)
            """)
    long countTakingOver(UUID id);
}
