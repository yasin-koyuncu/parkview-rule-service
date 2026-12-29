package com.parkview.ruleengine.engine;

import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.client.ActiveSessionDirectory;
import com.parkview.ruleengine.client.VehicleDirectory;
import com.parkview.ruleengine.config.RuleEngineProperties;
import com.parkview.ruleengine.domain.type.Fuel;
import com.parkview.ruleengine.domain.type.LimitFrom;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.ZoneRule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The rule engine: decides which violation, if any, an observed vehicle commits. First violation wins:
 *
 * <ol>
 *   <li>{@code NO_PARKING}: the spot type is {@code no_parking}, the deciding rule forbids parking, or parking is not
 *       allowed at all in the zone (or, for a spot without a zone, the site).</li>
 *   <li>{@code WRONG_VEHICLE_TYPE}: an {@code ev} spot and a vehicle known not to be electric.</li>
 *   <li>{@code WRONG_PERMIT}: the spot ({@code disabled} or {@code permit}) is reserved for other plates, or the plate lacks a
 *       permit the spot ({@code disabled}, or {@code permit} with its type) or the deciding zone rule ({@code permit_required})
 *       demands.</li>
 *   <li>{@code OVERSTAY}: the active session of the plate is older than the stay limit (rule, else the
 *       {@code timed}/{@code loading} spot's limit, else the zone's, or the site's for a spot without a zone).</li>
 *   <li>{@code BOUNDARY_EXCEEDED}: the vehicle is not inside the lines.</li>
 * </ol>
 *
 * <p>The rules are the effective rules of the spot (ADR 0009): the zone rules and the site rules for a spot in a zone, the
 * site rules alone for a spot without one; a spot without a zone is controlled exactly like one in a zone.
 *
 * <p>Whatever cannot be judged (unknown plate, unknown vehicle, no session, failed lookup) is not a violation
 * (fail open). Registry data, the permit query and the session query are used only when a decision needs them.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ViolationEvaluator {

    private final RuleSource ruleSource;
    private final RuleResolver ruleResolver;
    private final PermitDirectory permits;
    private final ActiveSessionDirectory sessions;
    private final VehicleDirectory vehicles;
    private final RuleEngineProperties properties;
    private final EngineMetrics metrics;

    /** The violation the observation commits, if any. */
    public Optional<ViolationType> evaluate(Observation observation) {
        return assess(observation).map(Finding::type);
    }

    /** The same decision, together with the plain-language text of the rule that decided it. */
    public Optional<Finding> assess(Observation observation) {
        metrics.observationEvaluated();
        ParkingSpot spot = observation.spot();
        List<ZoneRule> rules = ruleSource.rulesOf(spot.place());
        // the registry is asked with the country of the PLATE, not of the zone: a Norwegian car in a Swedish zone is looked up in Norway
        // (ADR 0025 D9); the zone's country only selects the holiday calendar in the resolver. The lookup is an enrichment, never a condition (D10).
        VehicleContext vehicle = new VehicleContext(observation.plate(), observation.detectedClass(),
                observation.plateCountry(), vehicles, properties.vehicleLookupEnabled());
        RuleOutcome outcome = ruleResolver.resolve(rules, observation.zone(), observation.at(), vehicle);

        if (spot.isNoParking() || outcome.noParking() || !observation.zone().allowsParking()) {
            return finding(ViolationType.NO_PARKING, observation, outcome, 0);
        }
        if (spot.isEv() && observation.plate() != null && vehicle.fuel() == Fuel.OTHER) {
            return finding(ViolationType.WRONG_VEHICLE_TYPE, observation, outcome, 0);
        }
        if (reservedForOthers(observation)) {
            // no zone rule decided it, and the text must not say that the plate lacks a kind of permit: it may hold one for the whole zone
            return Optional.of(new Finding(ViolationType.WRONG_PERMIT, RuleSummaries.reservedSpot(spot), List.of()));
        }
        if (lacksRequiredPermit(observation, outcome)) {
            return finding(ViolationType.WRONG_PERMIT, observation, outcome, 0);
        }
        if (overstays(observation, outcome)) {
            return finding(ViolationType.OVERSTAY, observation, outcome, effectiveLimitMinutes(observation, outcome));
        }
        return observation.insideLines() ? Optional.empty()
                : finding(ViolationType.BOUNDARY_EXCEEDED, observation, outcome, 0);
    }

    private static Optional<Finding> finding(ViolationType type, Observation observation, RuleOutcome outcome, int limitMinutes) {
        return Optional.of(new Finding(type, RuleSummaries.of(type, observation, outcome, limitMinutes), AppliedRules.of(type, outcome)));
    }

    /** An unknown plate cannot be told apart from the plates the spot is reserved for: not a violation. */
    private boolean reservedForOthers(Observation observation) {
        ParkingSpot spot = observation.spot();
        return spot.canBeReserved() && observation.plate() != null
                && permits.reservedForOthers(observation.plateCountry(), observation.plate(), spot.id(), observation.at());
    }

    /** One permit query for every permit type demanded (spot and rule), compared case-insensitively. */
    private boolean lacksRequiredPermit(Observation observation, RuleOutcome outcome) {
        Set<String> required = new LinkedHashSet<>();
        addRequired(required, observation.spot().requiredPermitType());
        addRequired(required, outcome.permitRequired());
        if (required.isEmpty()) {
            return false;
        }
        if (observation.plate() == null) {
            log.debug("Spot {} requires permit {} but the plate is unknown: cannot decide", observation.spot().id(), required);
            return false;
        }
        return !permits.holdsAll(observation.plateCountry(), observation.plate(), observation.spot().place(), observation.spot().id(), required, observation.at());
    }

    private static void addRequired(Set<String> required, String permitType) {
        if (permitType != null && !permitType.isBlank()) {
            required.add(permitType.trim().toLowerCase(Locale.ROOT));
        }
    }

    private boolean overstays(Observation observation, RuleOutcome outcome) {
        int limit = effectiveLimitMinutes(observation, outcome);
        if (limit <= 0) {
            return false;
        }
        if (observation.plate() == null) {
            log.debug("Spot {} has a stay limit but the plate is unknown: cannot decide", observation.spot().id());
            return false;
        }
        Optional<Instant> started = sessions.startOfActiveSession(observation.plateCountry(), observation.plate(), observation.spot().place());
        if (started.isEmpty()) {
            log.debug("No active session for {} at site {} zone {}: cannot decide overstay",
                    Plates.mask(observation.plate()), observation.spot().siteId(), observation.spot().zoneId());
            return false;
        }
        return Duration.between(countedFrom(observation, outcome, started.get()), observation.at()).compareTo(Duration.ofMinutes(limit)) > 0;
    }

    /**
     * From when the stay counts against the limit: the start of the session, except for a deciding rule with {@code limit_from =
     * WINDOW_START}, where it is the later of that and the start of the window occurrence the observation is in (ADR 0044).
     */
    private static Instant countedFrom(Observation observation, RuleOutcome outcome, Instant sessionStart) {
        ZoneRule limitRule = outcome.maxMinutesRule();
        if (limitRule == null || limitRule.limitFrom() != LimitFrom.WINDOW_START) {
            return sessionStart;
        }
        Instant windowStart = RuleSchedule.windowStart(limitRule, observation.at().atZone(observation.zone().timezone()));
        return windowStart != null && windowStart.isAfter(sessionStart) ? windowStart : sessionStart;
    }

    /**
     * Deciding rule's limit, else the spot's own (timed and loading spots), else the zone's or site's; zero means unlimited. A deciding rule
     * with stages and no OVER stage decides "no limit" and so also lifts the limit of the spot and of the zone.
     */
    private static int effectiveLimitMinutes(Observation observation, RuleOutcome outcome) {
        if (outcome.maxMinutesDecided()) {
            return outcome.maxMinutes();
        }
        if (observation.spot().ownMaxMinutes() > 0) {
            return observation.spot().ownMaxMinutes();
        }
        return observation.zone().maxMinutes();
    }
}
