package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.domain.value.ZoneRule;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.MonthDay;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Test builder for {@link ZoneRule}: by default an all-day, all-week, all-vehicle rule without any outcome. */
final class Rules {

    static final String ZONE = "zone-1";

    private UUID id = UUID.randomUUID();
    private int priority = 100;
    private List<String> vehicleTypes = List.of();
    private String permitRequired;
    private Set<Integer> weekdays = Set.of(1, 2, 3, 4, 5, 6, 7);
    private LocalTime start = LocalTime.MIDNIGHT;
    private LocalTime end = LocalTime.of(23, 59);
    private boolean appliesHolidays = true;
    private Integer maxMinutes;
    private boolean noParking;
    private LocalDate validFrom;
    private LocalDate validTo;
    private MonthDay seasonFrom;
    private MonthDay seasonTo;

    static Rules rule() {
        return new Rules();
    }

    Rules id(String id) {
        this.id = UUID.fromString(id);
        return this;
    }

    Rules priority(int priority) {
        this.priority = priority;
        return this;
    }

    Rules vehicles(String... codes) {
        this.vehicleTypes = List.of(codes);
        return this;
    }

    Rules permit(String permit) {
        this.permitRequired = permit;
        return this;
    }

    Rules weekdays(Integer... days) {
        this.weekdays = Set.of(days);
        return this;
    }

    Rules window(String start, String end) {
        this.start = LocalTime.parse(start);
        this.end = LocalTime.parse(end);
        return this;
    }

    Rules holidays(boolean appliesHolidays) {
        this.appliesHolidays = appliesHolidays;
        return this;
    }

    Rules maxMinutes(Integer maxMinutes) {
        this.maxMinutes = maxMinutes;
        return this;
    }

    Rules noParking() {
        this.noParking = true;
        return this;
    }

    /** The first and last local date the rule is in force, inclusive; null = no limit on that side (ADR 0047). */
    Rules validity(String from, String to) {
        this.validFrom = from == null ? null : LocalDate.parse(from);
        this.validTo = to == null ? null : LocalDate.parse(to);
        return this;
    }

    /** A yearly season as {@code MM-DD}, inclusive; either side null builds a half season, which validation refuses (ADR 0047). */
    Rules season(String from, String to) {
        this.seasonFrom = from == null ? null : MonthDay.parse("--" + from);
        this.seasonTo = to == null ? null : MonthDay.parse("--" + to);
        return this;
    }

    ZoneRule build() {
        return new ZoneRule(id, ZONE, "rule", priority, vehicleTypes, permitRequired, weekdays, start, end,
                appliesHolidays, maxMinutes, noParking, null, null, null, null, validFrom, validTo, seasonFrom, seasonTo);
    }
}
