package com.parkview.ruleengine.domain;

import com.parkview.platform.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.parkview.ruleengine.domain.converter.LowercaseViolationTypeConverter;
import com.parkview.ruleengine.domain.type.PaidMethod;
import com.parkview.ruleengine.domain.type.ViolationType;
/**
 * A fine issued for a violation. The table is this service's own (payment reads a fine through the internal API, ingestion-service
 * reads {@code id, site_id, image_path} through the published view {@code rules.v_fines}); this service is the only writer. A fine ends either paid (payment event or an operator) or voided (an operator), never both.
 */
@Entity
@Table(name = "fines")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Fine {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String plate;

    /** The registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9); copied from the violation, kept when the plate is anonymised. */
    @Column(nullable = false, updatable = false)
    private String country;

    @Column(name = "site_id", nullable = false)
    private String siteId;

    /** Null for a fine at a spot without a zone (ADR 0009). */
    @Column(name = "zone_id")
    private String zoneId;

    @Convert(converter = LowercaseViolationTypeConverter.class)
    @Column(nullable = false)
    private ViolationType reason;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    /** ISO 4217, upper case: the currency of the site when the fine was issued. */
    @Column(nullable = false)
    private String currency;

    @Column(name = "issued_at", nullable = false)
    private Instant issuedAt;

    @Column(nullable = false)
    private boolean paid;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "image_path")
    private String imagePath;

    /** The parking session that was active when the violation was detected; copied from the violation, null when there was none. */
    @Column(name = "session_id", updatable = false)
    private UUID sessionId;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    /** Set together with {@code paid} (database check {@code fines_paid_consistent_check}). */
    @Column(name = "paid_at")
    private Instant paidAt;

    /** {@code online | cash | transfer | other}; null while unpaid, set together with {@code paid}. */
    @Column(name = "paid_method")
    private String paidMethod;

    /** The operator who marked the fine as paid; null for online payments. */
    @Column(name = "paid_by")
    private UUID paidBy;

    @Column(name = "voided_at")
    private Instant voidedAt;

    /** Operator free text: shown in the audit trail to staff only, never logged; the retention job clears it from old closed fines. */
    @Column(name = "void_reason")
    private String voidReason;

    @Column(name = "voided_by")
    private UUID voidedBy;

    public static Fine issue(Violation violation, BigDecimal amount, String currency, UUID userId, Instant issuedAt) {
        Fine fine = new Fine();
        fine.plate = violation.getPlate();
        fine.country = violation.getCountry();
        fine.siteId = violation.getSiteId();
        fine.zoneId = violation.getZoneId();
        fine.reason = violation.getViolationType();
        fine.amount = Money.scale(amount, currency);
        fine.currency = currency;
        fine.issuedAt = issuedAt;
        fine.paid = false;
        fine.userId = userId;
        fine.imagePath = violation.getImagePath();
        fine.sessionId = violation.getSessionId();
        return fine;
    }

    public boolean isVoided() {
        return voidedAt != null;
    }

    /**
     * Records the payment. Idempotent: an already paid fine is left untouched and {@code false} is returned.
     *
     * @param by the operator, or null for an online payment
     * @throws IllegalStateException when the fine is voided (callers check first and report a conflict)
     */
    public boolean markPaid(Instant at, PaidMethod method, UUID by) {
        if (paid) {
            return false;
        }
        if (isVoided()) {
            throw new IllegalStateException("A voided fine cannot be paid");
        }
        paid = true;
        paidAt = at;
        paidMethod = method.wire();
        paidBy = by;
        return true;
    }

    /**
     * Voids the fine. Idempotent: an already voided fine is left untouched and {@code false} is returned.
     *
     * @throws IllegalStateException when the fine is paid (a refund is a separate flow)
     */
    public boolean voidFine(Instant at, String reason, UUID by) {
        if (isVoided()) {
            return false;
        }
        if (paid) {
            throw new IllegalStateException("A paid fine cannot be voided");
        }
        voidedAt = at;
        voidReason = reason;
        voidedBy = by;
        return true;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof Fine other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return Fine.class.hashCode();
    }
}
