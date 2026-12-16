package com.parkview.ruleengine.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import com.parkview.platform.security.Plates;

import java.time.Instant;
import java.util.UUID;

/**
 * Grants a plate the right to park in spots that require a given permit type (ADR 0009): in one zone, in the whole of a site
 * (zone id null), or at every site (site id and zone id null). A permit for a zone also names the zone's site. The plate is
 * stored in its normalised form together with the country that registered it (ADR 0025 D9): a permit for {@code ABC123} in
 * Sweden does not cover {@code ABC123} in another country. A permit can be tied to one spot (reserved parking, {@code spotId}): it
 * then covers that spot only.
 */
@Entity
@Table(name = "plate_permits")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlatePermit {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String plate;

    /** The registration country of the plate, ISO 3166-1 alpha-2 upper case. */
    @Column(nullable = false, updatable = false)
    private String country;

    @Column(name = "permit_type", nullable = false)
    private String permitType;

    /** Null: valid at every site. */
    @Column(name = "site_id")
    private String siteId;

    /** Null: valid in the whole site (or at every site when {@code siteId} is null too). */
    @Column(name = "zone_id")
    private String zoneId;

    /** Null: not tied to a spot. Set: reserved parking, the permit covers this spot and no other (its site and zone are the spot's). */
    @Column(name = "spot_id")
    private UUID spotId;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_to")
    private Instant validTo;

    /** When the notice at the first threshold was claimed (or skipped on purpose); null until then. */
    @Column(name = "expiry_soon_sent_at")
    private Instant expirySoonSentAt;

    /** When the notice at the second threshold was claimed (or skipped on purpose); null until then. */
    @Column(name = "expiry_urgent_sent_at")
    private Instant expiryUrgentSentAt;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    /** Grants the permit to a Swedish plate ({@link Plates#DEFAULT_COUNTRY}); use the overload with a country for any other plate. */
    public static PlatePermit grant(String plate, String permitType, String siteId, String zoneId,
                                    Instant validFrom, Instant validTo, String createdBy) {
        return grant(plate, Plates.DEFAULT_COUNTRY, permitType, siteId, zoneId, validFrom, validTo, createdBy);
    }

    /**
     * @param country the registration country of the plate, upper-case ISO 3166-1 alpha-2
     * @param siteId  null for a permit valid at every site
     * @param zoneId  null for a permit valid in the whole site; a zone needs its site
     */
    public static PlatePermit grant(String plate, String country, String permitType, String siteId, String zoneId,
                                    Instant validFrom, Instant validTo, String createdBy) {
        return grant(plate, country, permitType, siteId, zoneId, null, validFrom, validTo, createdBy);
    }

    /**
     * @param spotId reserved parking: the one spot the permit covers, or null; a spot permit names the site of the spot (and its zone, when it has one)
     */
    public static PlatePermit grant(String plate, String country, String permitType, String siteId, String zoneId, UUID spotId,
                                    Instant validFrom, Instant validTo, String createdBy) {
        if (country == null || !country.matches("[A-Z]{2}")) {
            throw new IllegalArgumentException("The country of a plate is a two-letter upper-case code");
        }
        if (validTo != null && !validTo.isAfter(validFrom)) {
            throw new IllegalArgumentException("validTo must be after validFrom");
        }
        if (zoneId != null && siteId == null) {
            throw new IllegalArgumentException("A permit for a zone names the site of the zone");
        }
        if (spotId != null && siteId == null) {
            throw new IllegalArgumentException("A permit for a spot names the site of the spot");
        }
        PlatePermit permit = new PlatePermit();
        permit.plate = plate;
        permit.country = country;
        permit.permitType = permitType.trim();
        permit.siteId = siteId;
        permit.zoneId = zoneId;
        permit.spotId = spotId;
        permit.validFrom = validFrom;
        permit.validTo = validTo;
        permit.createdBy = createdBy;
        return permit;
    }

    /** Valid at every site: only an administrator grants, sees to and revokes it as such. */
    public boolean isGlobal() {
        return siteId == null && zoneId == null;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof PlatePermit other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return PlatePermit.class.hashCode();
    }
}
