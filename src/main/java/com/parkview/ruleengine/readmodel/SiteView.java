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
 * Read-only view of {@code mapping.v_sites}, the published view of the sites of parking-mapping-service (ADR 0009, ADR 0010). A site is the place: it owns the
 * spots and, outside its zones, its own rules and tariff. rule-service needs the street address for the events, and the stay
 * limit, whether parking is allowed, country and timezone to evaluate the site rules at a spot without a zone, and the currency of the fines issued at the site.
 * {@code price_per_hour} null means free, {@code max_minutes} null no limit. Maps just the columns used; never written by
 * this service and never created by its Liquibase changelog.
 */
@Entity
@Immutable
@Table(schema = "mapping", name = "v_sites")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SiteView {

    @Id
    private String id;

    @Column(name = "name")
    private String name;

    @Column(name = "address")
    private String address;

    @Column(name = "country")
    private String country;

    @Column(name = "currency")
    private String currency;

    @Column(name = "timezone")
    private String timezone;

    @Column(name = "price_per_hour")
    private Integer pricePerHour;

    @Column(name = "max_minutes")
    private Integer maxMinutes;

    @Column(name = "allows_parking")
    private boolean allowsParking;

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof SiteView other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return SiteView.class.hashCode();
    }
}
