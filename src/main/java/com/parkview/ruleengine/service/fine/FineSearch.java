package com.parkview.ruleengine.service.fine;

import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.domain.Dispute;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.type.DisputeStatus;
import com.parkview.ruleengine.domain.type.ViolationType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What a list of fines across sites is narrowed to; a null part does not narrow.
 *
 * @param siteIds       the sites the fines may be at, {@code null} for every site (an administrator); no sites, no fines
 * @param zoneId        only the fines of this zone
 * @param state         only the fines in this state
 * @param includeVoided also list voided fines when no state is asked for
 * @param plate         the start of a plate as typed, or its country followed by the start ("NO AB")
 * @param from          issued at or after
 * @param to            issued before
 */
public record FineSearch(List<String> siteIds, String zoneId, ViolationType reason, State state, boolean includeVoided,
                         String plate, Instant from, Instant to) {

    /** Voided beats paid beats unpaid; disputed is a fine with an open dispute that is not voided. */
    public enum State {
        UNPAID, PAID, VOIDED, DISPUTED
    }

    /** Only letters and digits reach the pattern of the database, so a typed "%" or "_" is no wildcard. */
    private static final Pattern PLATE_START = Pattern.compile("^[A-Z0-9]{1,10}$");

    Specification<Fine> specification() {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            if (siteIds != null) {
                all.add(siteIds.isEmpty() ? cb.disjunction() : root.get("siteId").in(siteIds));
            }
            if (zoneId != null) {
                all.add(cb.equal(root.get("zoneId"), zoneId));
            }
            if (reason != null) {
                all.add(cb.equal(root.get("reason"), reason));
            }
            if (state == State.VOIDED) {
                all.add(cb.isNotNull(root.get("voidedAt")));
            } else if (state != null || !includeVoided) {
                all.add(cb.isNull(root.get("voidedAt")));
            }
            if (state == State.UNPAID || state == State.PAID) {
                all.add(cb.equal(root.get("paid"), state == State.PAID));
            }
            if (state == State.DISPUTED) {
                Subquery<UUID> open = query.subquery(UUID.class);
                Root<Dispute> dispute = open.from(Dispute.class);
                open.select(dispute.get("id")).where(cb.equal(dispute.get("fineId"), root.get("id")),
                        cb.equal(dispute.get("status"), DisputeStatus.OPEN));
                all.add(cb.exists(open));
            }
            String start = Plates.normalizeOrNull(plate);
            if (start != null) {
                if (!PLATE_START.matcher(start).matches()) {
                    all.add(cb.disjunction());
                } else {
                    Predicate plateStarts = cb.like(root.get("plate"), start + "%");
                    all.add(start.length() <= 2 ? plateStarts : cb.or(plateStarts,
                            cb.and(cb.equal(root.get("country"), start.substring(0, 2)), cb.like(root.get("plate"), start.substring(2) + "%"))));
                }
            }
            if (from != null) {
                all.add(cb.greaterThanOrEqualTo(root.get("issuedAt"), from));
            }
            if (to != null) {
                all.add(cb.lessThan(root.get("issuedAt"), to));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };
    }
}
