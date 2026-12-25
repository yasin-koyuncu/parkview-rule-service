package com.parkview.ruleengine.repository;

import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.type.ViolationType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A plate is always (country, plate): the same text in two countries is two plates (ADR 0025 D9). */
public interface FineRepository extends JpaRepository<Fine, UUID>, JpaSpecificationExecutor<Fine> {

    Page<Fine> findByCountryAndPlate(String country, String plate, Pageable pageable);

    Page<Fine> findByCountryAndPlateAndVoidedAtIsNull(String country, String plate, Pageable pageable);

    /** The fines of a plate in the given zones only (an operator sees nothing outside their zones); the collection must not be empty. */
    Page<Fine> findByCountryAndPlateAndZoneIdIn(String country, String plate, Collection<String> zoneIds, Pageable pageable);

    Page<Fine> findByCountryAndPlateAndZoneIdInAndVoidedAtIsNull(String country, String plate, Collection<String> zoneIds, Pageable pageable);

    Page<Fine> findByZoneId(String zoneId, Pageable pageable);

    Page<Fine> findByZoneIdAndVoidedAtIsNull(String zoneId, Pageable pageable);

    Page<Fine> findByZoneIdAndPaid(String zoneId, boolean paid, Pageable pageable);

    Page<Fine> findByZoneIdAndPaidAndVoidedAtIsNull(String zoneId, boolean paid, Pageable pageable);

    /** The fines of a plate at the given sites only (an operator sees nothing outside their sites); the collection must not be empty. */
    Page<Fine> findByCountryAndPlateAndSiteIdIn(String country, String plate, Collection<String> siteIds, Pageable pageable);

    Page<Fine> findByCountryAndPlateAndSiteIdInAndVoidedAtIsNull(String country, String plate, Collection<String> siteIds, Pageable pageable);

    /** The fines of a site, in its zones and outside them. */
    Page<Fine> findBySiteId(String siteId, Pageable pageable);

    Page<Fine> findBySiteIdAndVoidedAtIsNull(String siteId, Pageable pageable);

    Page<Fine> findBySiteIdAndPaid(String siteId, boolean paid, Pageable pageable);

    Page<Fine> findBySiteIdAndPaidAndVoidedAtIsNull(String siteId, boolean paid, Pageable pageable);

    /** The unpaid fines of one site in one currency, voided ones left out. */
    interface UnpaidAtSite {
        String getSiteId();

        String getCurrency();

        long getUnpaid();

        BigDecimal getAmount();

        Instant getOldestIssuedAt();

        /** How many of them were issued before the asked moment. */
        long getOldCount();
    }

    /** Of every site that has an unpaid fine, ordered by site and currency. */
    @Query("select f.siteId as siteId, f.currency as currency, count(f) as unpaid, sum(f.amount) as amount, min(f.issuedAt) as oldestIssuedAt, "
            + "sum(case when f.issuedAt < :oldBefore then 1 else 0 end) as oldCount from Fine f "
            + "where f.paid = false and f.voidedAt is null group by f.siteId, f.currency order by f.siteId, f.currency")
    List<UnpaidAtSite> countUnpaidPerSite(Instant oldBefore);

    /** Same, of the given sites only; the collection must not be empty. */
    @Query("select f.siteId as siteId, f.currency as currency, count(f) as unpaid, sum(f.amount) as amount, min(f.issuedAt) as oldestIssuedAt, "
            + "sum(case when f.issuedAt < :oldBefore then 1 else 0 end) as oldCount from Fine f "
            + "where f.paid = false and f.voidedAt is null and f.siteId in :siteIds group by f.siteId, f.currency order by f.siteId, f.currency")
    List<UnpaidAtSite> countUnpaidPerSiteIn(Collection<String> siteIds, Instant oldBefore);

    /**
     * Whether the plate was fined for this reason in this zone since {@code since}, voided or not. Independent of the spot:
     * a spot that was deleted and drawn again no longer carries the violation (cascade) and has a new id.
     */
    boolean existsByCountryAndPlateAndZoneIdAndReasonAndIssuedAtGreaterThanEqual(String country, String plate, String zoneId, ViolationType reason, Instant since);

    /** Same, for a spot without a zone: the fines of the site that have no zone either. */
    boolean existsByCountryAndPlateAndSiteIdAndZoneIdIsNullAndReasonAndIssuedAtGreaterThanEqual(String country, String plate,
                                                                                              String siteId, ViolationType reason,
                                                                                              Instant since);

    /** When the plate was fined for this reason in this zone since {@code since}, voided or not (the count and days of an offence). */
    @Query("select f.issuedAt from Fine f where f.country = :country and f.plate = :plate and f.zoneId = :zoneId and f.reason = :reason and f.issuedAt >= :since")
    List<Instant> issuedAtOfZone(String country, String plate, String zoneId, ViolationType reason, Instant since);

    /** Same, for a place without a zone: the fines of the site that have no zone either. */
    @Query("select f.issuedAt from Fine f where f.country = :country and f.plate = :plate and f.siteId = :siteId and f.zoneId is null and f.reason = :reason and f.issuedAt >= :since")
    List<Instant> issuedAtOfSite(String country, String plate, String siteId, ViolationType reason, Instant since);

    /**
     * Locks the row until the end of the transaction. Void, manual payment and the online payment event all decide on
     * the current state ("unpaid and not voided"), so they must not interleave.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from Fine f where f.id = :id")
    Optional<Fine> findByIdForUpdate(UUID id);
}
