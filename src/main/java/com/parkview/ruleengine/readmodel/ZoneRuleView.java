package com.parkview.ruleengine.readmodel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Read-only view of {@code mapping.v_zone_rules}, the published view of the rules operators edit in the operator UI
 * (owned by parking-mapping-service, ADR 0010). A row with a zone is a zone rule, a row without one a site rule (ADR 0009).
 * {@code start_time} and {@code end_time} are {@code time} columns,
 * {@code vehicle_types} is {@code text[]} and {@code weekdays} {@code int[]}.
 *
 * <p>The two time columns are read as text ({@code HH:mm:ss}) and parsed by the adapter: mapping a {@code time} column to {@code LocalTime} goes through
 * {@code java.sql.Time}, which together with {@code hibernate.jdbc.time_zone=UTC} shifts the value by the UTC offset of
 * the JVM default zone (22:00 became 23:00 on a Stockholm host).
 * The last four columns (ADR 0044) are {@code day_types} ({@code text[]}, null for a legacy rule), {@code stages} ({@code jsonb}, read as
 * text and parsed by the adapter, null for a legacy rule), {@code limit_from} and {@code daily_cap}.
 * The four after them (ADR 0047, mapping-service changeset 5) are {@code valid_from} and {@code valid_to} ({@code date}, read as {@code yyyy-MM-dd}
 * text for the same reason as the times: a {@code date} column mapped to a date type can move by a day with another JDBC or JVM time zone, and a
 * day is what this is about) and {@code season_from} and {@code season_to} ({@code MM-DD} text).
 * Maps just the columns used (not the price); never written by this service and never created by its Liquibase changelog.
 */
@Entity
@Immutable
@Table(schema = "mapping", name = "v_zone_rules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ZoneRuleView {

    @Id
    private UUID id;

    /** The site the rule belongs to (ADR 0009); never null. */
    @Column(name = "site_id")
    private String siteId;

    /** The zone of a zone rule; null for a site rule, which applies in the whole site, inside its zones too. */
    @Column(name = "zone_id")
    private String zoneId;

    @Column(name = "label")
    private String label;

    @Column(name = "priority")
    private int priority;

    @Column(name = "enabled")
    private boolean enabled;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "vehicle_types", columnDefinition = "text[]")
    private String[] vehicleTypes;

    @Column(name = "permit_required")
    private String permitRequired;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "weekdays", columnDefinition = "integer[]")
    private Integer[] weekdays;

    @Formula("cast(start_time as text)")
    private String startTime;

    @Formula("cast(end_time as text)")
    private String endTime;

    @Column(name = "applies_holidays")
    private boolean appliesHolidays;

    @Column(name = "max_minutes")
    private Integer maxMinutes;

    @Column(name = "no_parking")
    private boolean noParking;

    /** {@code WEEKDAY}, {@code DAY_BEFORE_HOLIDAY}, {@code HOLIDAY}; null for a legacy rule. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "day_types", columnDefinition = "text[]")
    private String[] dayTypes;

    /** The stages as JSON text ({@code [{"minutes":120,"kind":"DISC"},{"minutes":null,"kind":"OVER"}]}); null for a legacy rule. */
    @Formula("cast(stages as text)")
    private String stages;

    /** {@code ARRIVAL} or {@code WINDOW_START}. */
    @Column(name = "limit_from")
    private String limitFrom;

    @Column(name = "daily_cap")
    private BigDecimal dailyCap;

    /** First local date the rule is in force, {@code yyyy-MM-dd}, null = no limit (ADR 0047). Read as text like the times: see the class comment. */
    @Formula("to_char(valid_from, 'YYYY-MM-DD')")
    private String validFrom;

    /** Last local date the rule is in force, {@code yyyy-MM-dd}, null = no limit. */
    @Formula("to_char(valid_to, 'YYYY-MM-DD')")
    private String validTo;

    /** First day of the yearly season, {@code MM-DD}, null = no season; set together with {@code seasonTo}. */
    @Column(name = "season_from")
    private String seasonFrom;

    /** Last day of the yearly season, {@code MM-DD}; may be before the start (the season wraps over New Year). */
    @Column(name = "season_to")
    private String seasonTo;

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof ZoneRuleView other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return ZoneRuleView.class.hashCode();
    }
}
