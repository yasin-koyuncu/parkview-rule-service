package com.parkview.ruleengine.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.domain.type.ResolutionReason;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.AppliedRule;
/**
 * An open or closed breach of a parking rule by one plate in one spot. At most one <em>open</em>
 * violation exists per plate (with its country), spot and type (partial unique index {@code spot_violations_open_uq}): the same plate
 * text in two countries is two plates (ADR 0025 D9). It belongs to the site of the spot, and to its zone only when the spot has one (ADR 0009).
 *
 * <p>Detections never update this entity through dirty checking (that could overwrite a concurrent
 * fine); touching and resolving are atomic statements in {@code ViolationRepository}.
 */
@Entity
@Table(name = "spot_violations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Violation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "spot_id", nullable = false)
    private UUID spotId;

    @Column(name = "site_id", nullable = false)
    private String siteId;

    /** Null for a spot without a zone. */
    @Column(name = "zone_id")
    private String zoneId;

    @Column(nullable = false)
    private String plate;

    /** The registration country of the plate, ISO 3166-1 alpha-2 upper case; not the country of the site (ADR 0025 D9). */
    @Column(nullable = false, updatable = false)
    private String country;

    @Column(name = "user_id")
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "violation_type", nullable = false)
    private ViolationType violationType;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    @Column(name = "grace_until", nullable = false)
    private Instant graceUntil;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolution_reason")
    private ResolutionReason resolutionReason;

    @Column(name = "fine_issued_at")
    private Instant fineIssuedAt;

    @Column(name = "fine_id")
    private UUID fineId;

    @Column(name = "image_path")
    private String imagePath;

    /** The active parking session at the place when the violation was detected; null when there was none (no foreign key: another service's table). */
    @Column(name = "session_id", updatable = false)
    private UUID sessionId;

    @Column(name = "notified_at")
    private Instant notifiedAt;

    /** Plain-language text of the rule that decided this violation when it was opened; null for older rows. */
    @Column(name = "rule_summary", updatable = false)
    private String ruleSummary;

    /**
     * The rules that decided this violation, as data and as they were when it was opened (review F17); an empty list when no rule decided it
     * (the spot type, the zone, the spot's own limit), null for rows opened before this was recorded. A copy: editing a rule later changes nothing here.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "applied_rules", updatable = false, columnDefinition = "jsonb")
    private List<AppliedRule> appliedRules;

    /**
     * Set by the fine sweep when the fine could not be issued (site without currency, no amount configured): the violation is not
     * a candidate of the sweep before this time. Null when never deferred; needs no cleanup once the violation is fined or resolved.
     */
    @Column(name = "fining_retry_at")
    private Instant finingRetryAt;

    /**
     * When the reminder that the grace period is about to end was published (ADR 0026 D9); null while none was. Set only by the guarded update
     * {@code ViolationRepository.markReminded}, which is what makes the reminder go out once however many instances sweep.
     */
    @Column(name = "reminded_at")
    private Instant remindedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    /**
     * Opens a new violation that is first seen {@code detectedAt} and fined once {@code graceUntil} has passed. The plate is taken as
     * Swedish ({@link Plates#DEFAULT_COUNTRY}); use the overload with a country for any other plate.
     */
    public static Violation open(UUID spotId, String siteId, String zoneId, String plate, UUID userId,
                                 ViolationType type, Instant detectedAt, Instant graceUntil) {
        return open(spotId, siteId, zoneId, plate, userId, type, detectedAt, graceUntil, null);
    }

    /** Same, remembering the text of the rule that decided it (frozen into the evidence when the fine is issued); Swedish plate. */
    public static Violation open(UUID spotId, String siteId, String zoneId, String plate, UUID userId,
                                 ViolationType type, Instant detectedAt, Instant graceUntil, String ruleSummary) {
        return open(spotId, siteId, zoneId, plate, userId, type, detectedAt, graceUntil, ruleSummary, null);
    }

    /** Same, linked to the parking session that was active at the place ({@code sessionId}, null when none was); Swedish plate. */
    public static Violation open(UUID spotId, String siteId, String zoneId, String plate, UUID userId,
                                 ViolationType type, Instant detectedAt, Instant graceUntil, String ruleSummary, UUID sessionId) {
        return open(spotId, siteId, zoneId, plate, Plates.DEFAULT_COUNTRY, userId, type, detectedAt, graceUntil, ruleSummary, sessionId);
    }

    /**
     * The full form: the plate together with the country that registered it (upper-case ISO 3166-1 alpha-2).
     *
     * @throws IllegalArgumentException without a site, or when the country is not an upper-case two-letter code
     */
    public static Violation open(UUID spotId, String siteId, String zoneId, String plate, String country, UUID userId,
                                 ViolationType type, Instant detectedAt, Instant graceUntil, String ruleSummary, UUID sessionId) {
        return open(spotId, siteId, zoneId, plate, country, userId, type, detectedAt, graceUntil, ruleSummary, null, sessionId);
    }

    /**
     * The form that also records the rules that decided the violation as data ({@code null}: not recorded).
     */
    public static Violation open(UUID spotId, String siteId, String zoneId, String plate, String country, UUID userId,
                                 ViolationType type, Instant detectedAt, Instant graceUntil, String ruleSummary, List<AppliedRule> appliedRules,
                                 UUID sessionId) {
        if (siteId == null) {
            throw new IllegalArgumentException("A violation belongs to a site");
        }
        if (country == null || !country.matches("[A-Z]{2}")) {
            throw new IllegalArgumentException("The country of a plate is a two-letter upper-case code");
        }
        Violation v = new Violation();
        v.ruleSummary = ruleSummary;
        v.appliedRules = appliedRules == null ? null : List.copyOf(appliedRules);
        v.sessionId = sessionId;
        v.spotId = spotId;
        v.siteId = siteId;
        v.zoneId = zoneId;
        v.plate = plate;
        v.country = country;
        v.userId = userId;
        v.violationType = type;
        v.detectedAt = detectedAt;
        v.lastSeenAt = detectedAt;
        v.graceUntil = graceUntil;
        return v;
    }

    /** Neither resolved nor fined. */
    public boolean isActive() {
        return resolvedAt == null && fineIssuedAt == null;
    }

    /** Records the fine; only an active violation can be fined. */
    public void markFined(UUID fine, Instant at) {
        if (!isActive()) {
            throw new IllegalStateException("Violation " + id + " is not active");
        }
        this.fineId = fine;
        this.fineIssuedAt = at;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof Violation other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return Violation.class.hashCode();
    }
}
