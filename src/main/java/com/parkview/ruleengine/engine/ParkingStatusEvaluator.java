package com.parkview.ruleengine.engine;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.HolidayCalendar;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.config.RuleEngineProperties;
import com.parkview.ruleengine.country.CountryRules;
import com.parkview.ruleengine.country.CountryRulesRegistry;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Decides what applies to a running parking session now and when that changes (ADR 0026), from the same rules the violation engine uses
 * ({@link RuleResolver}), so the answer the driver sees and the violation the camera raises cannot disagree about the rules.
 *
 * <p>The place is the session's site, narrowed to its zone: the spot is not known here, so a rule of a spot (a {@code permit} or
 * {@code no_parking} spot) shows up only through the open violation of the parking ({@link ParkingStatus#withViolation}). Order: parking not
 * allowed, then a permit demanded, then the tariff of the place (free, free up to a limit, charged). The limit is the deciding rule's, else the
 * place's.
 *
 * <p>The next change is found by looking at every moment a rule window starts or ends, and at every midnight (a weekday or a holiday starts there),
 * in the coming {@value #LOOK_AHEAD_DAYS} days, and taking the first at which mode or limit differs. Whether the plate holds a permit is
 * asked once per permit type, for the moment of the request.
 */
@Component
@RequiredArgsConstructor
public class ParkingStatusEvaluator {

    static final int LOOK_AHEAD_DAYS = 7;

    private final RuleResolver resolver;
    private final PermitDirectory permits;
    private final VehicleDirectory vehicles;
    private final HolidayCalendar holidays;
    private final CountryRulesRegistry countries;
    private final RuleEngineProperties properties;

    /** The session whose status is wanted: who is parked where since when. {@code plate} is normalised, {@code plateCountry} is the plate's own. */
    public record Subject(UUID sessionId, String plate, String plateCountry, Place place, Instant startedAt) {
    }

    /**
     * @param rules        the effective rules of the place (zone rules and site rules)
     * @param place        master data of the zone, or of the site for a session without a zone
     * @param pricePerHour the tariff of the place, null (or zero) when free
     * @param now          the moment the status is for
     */
    public ParkingStatus evaluate(Subject subject, List<ZoneRule> rules, ZoneInfo place, Integer pricePerHour, Instant now) {
        VehicleContext vehicle = new VehicleContext(subject.plate(), null, subject.plateCountry(), vehicles, properties.vehicleLookupEnabled());
        Map<String, Boolean> holds = new HashMap<>();
        Snapshot current = snapshot(rules, place, now, vehicle, subject, pricePerHour, now, holds);
        ParkingStatus.Change next = nextChange(rules, place, now, vehicle, subject, pricePerHour, holds, current);

        CountryRules country = countries.forCountry(place.country());
        var dayType = country.dayTypeOf(now.atZone(place.timezone()).toLocalDate(), date -> holidays.isHoliday(place.country(), date));
        Integer limit = current.limitMinutes() > 0 ? current.limitMinutes() : null;
        Instant counted = current.windowStart() != null && current.windowStart().isAfter(subject.startedAt()) ? current.windowStart() : subject.startedAt();
        Instant limitAt = limit == null ? null : counted.plus(Duration.ofMinutes(limit));
        boolean free = free(pricePerHour);
        return new ParkingStatus(subject.sessionId(), current.mode(), dayType, free ? null : pricePerHour, limit, current.permit(),
                current.ruleLabel(), limitAt, null, null, next);
    }

    /**
     * What applies at one moment. {@code windowStart} is the start of the window of the limit rule when that counts its limit from the window
     * start ({@code limit_from = WINDOW_START}), else null: the limit then counts from the later of this and the start of the session.
     */
    private record Snapshot(ParkingMode mode, int limitMinutes, String permit, String ruleLabel, Instant windowStart) {
        Snapshot(ParkingMode mode, int limitMinutes, String permit, String ruleLabel) {
            this(mode, limitMinutes, permit, ruleLabel, null);
        }

        boolean sameAs(Snapshot other) {
            return mode == other.mode && limitMinutes == other.limitMinutes;
        }
    }

    private Snapshot snapshot(List<ZoneRule> rules, ZoneInfo place, Instant at, VehicleContext vehicle, Subject subject, Integer pricePerHour,
                              Instant permitCheckedAt, Map<String, Boolean> holds) {
        RuleOutcome outcome = resolver.resolve(rules, place, at, vehicle);
        // a rule with stages and no OVER stage decides "no limit", which also lifts the limit of the place
        int limit = outcome.maxMinutesDecided() ? outcome.maxMinutes() : place.maxMinutes();
        if (outcome.noParking() || !place.allowsParking()) {
            ZoneRule rule = outcome.noParkingRule();
            return new Snapshot(ParkingMode.PROHIBITED, 0, null, rule == null ? null : rule.label());
        }
        String permit = outcome.permitRequired();
        if (permit != null) {
            String type = permit.trim().toLowerCase(java.util.Locale.ROOT);
            boolean holdsIt = holds.computeIfAbsent(type, t -> subject.plate() != null
                    && permits.holdsAll(subject.plateCountry(), subject.plate(), subject.place(), Set.of(t), permitCheckedAt));
            ZoneRule rule = outcome.permitRule();
            return new Snapshot(holdsIt ? ParkingMode.PERMIT_OK : ParkingMode.PERMIT_MISSING, 0, type, rule == null ? null : rule.label());
        }
        ZoneRule limitRule = outcome.maxMinutesRule();
        String label = limitRule == null ? null : limitRule.label();
        Instant windowStart = limit > 0 && limitRule != null && limitRule.limitFrom() == LimitFrom.WINDOW_START
                ? RuleSchedule.windowStart(limitRule, at.atZone(place.timezone())) : null;
        if (free(pricePerHour)) {
            return new Snapshot(limit > 0 ? ParkingMode.FREE_TIMED : ParkingMode.FREE, limit, null, label, windowStart);
        }
        return new Snapshot(ParkingMode.PAID, limit, null, label, windowStart);
    }

    private ParkingStatus.Change nextChange(List<ZoneRule> rules, ZoneInfo place, Instant now, VehicleContext vehicle, Subject subject,
                                            Integer pricePerHour, Map<String, Boolean> holds, Snapshot current) {
        for (Instant candidate : boundaries(rules, place.timezone(), now)) {
            Snapshot there = snapshot(rules, place, candidate, vehicle, subject, pricePerHour, now, holds);
            if (!there.sameAs(current)) {
                return new ParkingStatus.Change(candidate, there.mode(), there.limitMinutes() > 0 ? there.limitMinutes() : null, there.ruleLabel());
            }
        }
        return null;
    }

    /** Every moment after {@code now}, in the next days, at which a rule window starts or ends or a new day begins, earliest first. */
    private static Set<Instant> boundaries(List<ZoneRule> rules, ZoneId zone, Instant now) {
        Set<Instant> moments = new TreeSet<>();
        LocalDate today = now.atZone(zone).toLocalDate();
        for (int d = 0; d <= LOOK_AHEAD_DAYS; d++) {
            LocalDate date = today.plusDays(d);
            addIfAfter(moments, date.atStartOfDay(zone).toInstant(), now);
            for (ZoneRule rule : rules) {
                addIfAfter(moments, date.atTime(rule.start()).atZone(zone).toInstant(), now);
                addIfAfter(moments, date.atTime(rule.end()).atZone(zone).toInstant(), now);
            }
        }
        moments.removeIf(m -> m.isAfter(now.plus(Duration.ofDays(LOOK_AHEAD_DAYS))));
        return moments;
    }

    private static void addIfAfter(Set<Instant> moments, Instant moment, Instant now) {
        if (moment.isAfter(now)) {
            moments.add(moment);
        }
    }

    private static boolean free(Integer pricePerHour) {
        return pricePerHour == null || pricePerHour <= 0;
    }
}
