package com.parkview.ruleengine.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * The claim of the notice before the longest stay of one parking session (ADR 0036): written once per session, with or without an event. Only read by
 * the sweep (the row is written by {@code SessionLimitNoticeRepository.claim}, which is atomic across instances).
 */
@Entity
@Table(name = "session_limit_notices")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SessionLimitNotice {

    @Id
    @Column(name = "session_id")
    private UUID sessionId;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;
}
