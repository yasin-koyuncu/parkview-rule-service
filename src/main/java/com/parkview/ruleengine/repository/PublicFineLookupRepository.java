package com.parkview.ruleengine.repository;

import com.parkview.ruleengine.domain.PublicFineLookup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PublicFineLookupRepository extends JpaRepository<PublicFineLookup, Long> {

    /** The times of the wrong plates of a fine number since {@code since}, oldest first; served by {@code fine_public_lookups_fine_at_idx}. */
    @Query("select l.at from PublicFineLookup l where l.fineId = :fineId and l.outcome = 'not_found' and l.at >= :since order by l.at asc")
    List<Instant> failuresSince(UUID fineId, Instant since);

    /**
     * Takes the transaction-scoped Postgres advisory lock of one key and waits for it; it is released at the end of the transaction. A
     * number that does not exist has no row to lock, so the lock is on a key made of the number ({@code hashtextextended} is the 64-bit
     * hash Postgres has for this, a collision of two keys only makes two numbers wait for each other). Must run in a transaction.
     * The {@code cast} is only there because the function returns {@code void}, which JPA cannot read as a result.
     */
    @Query(value = "select cast(pg_advisory_xact_lock(hashtextextended(:key, 0)) as text)", nativeQuery = true)
    String lockXact(String key);

    /** Deletes up to {@code limit} rows older than {@code before}; returns how many (the job repeats while a full batch was deleted). */
    @Modifying
    @Query(value = """
            delete from fine_public_lookups where id in (
                select id from fine_public_lookups where at < :before order by at limit :limit)""", nativeQuery = true)
    int deleteOlderThan(Instant before, int limit);
}
