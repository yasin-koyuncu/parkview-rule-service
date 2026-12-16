package com.parkview.ruleengine.repository;

import com.parkview.ruleengine.domain.SessionLimitNotice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

/** The claims of the notice before the longest stay (ADR 0036). */
public interface SessionLimitNoticeRepository extends JpaRepository<SessionLimitNotice, UUID> {

    /** Claims the notice of a session; 1 when this call did, 0 when another instance (or an earlier sweep) already had. */
    @Modifying
    @Query(value = "insert into session_limit_notices (session_id, sent_at) values (:sessionId, :at) on conflict (session_id) do nothing", nativeQuery = true)
    int claim(@Param("sessionId") UUID sessionId, @Param("at") Instant at);

    /** Removes the claims older than {@code before}: a parking is long over by then. */
    @Modifying
    @Query("delete from SessionLimitNotice n where n.sentAt < :before")
    int purgeOlderThan(@Param("before") Instant before);
}
