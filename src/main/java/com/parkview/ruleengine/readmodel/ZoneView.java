package com.parkview.ruleengine.readmodel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * Read-only view of {@code mapping.v_zones}, the published view of the zones of parking-mapping-service (ADR 0010).
 * rule-service needs the street address to enrich {@code violation.created} and {@code fine.issued} events, the site
 * the zone belongs to (ADR 0009), and the stay limit, whether parking is allowed, country and timezone to evaluate rules. {@code country} and {@code timezone} may be null
 * (the engine then assumes {@code SE} and {@code Europe/Stockholm}).
 * Maps just the columns used; never written by this service and never created by its Liquibase changelog.
 */
@Entity
@Immutable
@Table(schema = "mapping", name = "v_zones")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ZoneView {

    @Id
    private String id;

    @Column(name = "site_id")
    private String siteId;

    @Column(name = "address")
    private String address;

    @Column(name = "allows_parking")
    private boolean allowsParking;

    /** Price per started hour of the zone, null means free ({@code v_zones.price_per_hour}). */
    @Column(name = "price_per_hour")
    private Integer pricePerHour;

    @Column(name = "max_minutes")
    private Integer maxMinutes;

    @Column(name = "country")
    private String country;

    @Column(name = "timezone")
    private String timezone;

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof ZoneView other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return ZoneView.class.hashCode();
    }
}
