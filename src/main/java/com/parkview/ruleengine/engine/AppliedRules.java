package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.AppliedRule;
import com.parkview.ruleengine.domain.value.ZoneRule;

import java.util.List;

/**
 * The rules that decided a violation, as data (review F17): the same decision as the text of {@link RuleSummaries}, so the two cannot
 * disagree. Empty when no rule decided it: the spot type, the zone not allowing parking, an electric-vehicle spot, the spot's own stay
 * limit or the zone's, or the lines of the spot.
 */
final class AppliedRules {

    private AppliedRules() {
    }

    static List<AppliedRule> of(ViolationType type, RuleOutcome outcome) {
        return switch (type) {
            case NO_PARKING -> one(outcome.noParkingRule(), AppliedRule.NO_PARKING);
            case WRONG_PERMIT -> one(outcome.permitRule(), AppliedRule.PERMIT);
            case OVERSTAY -> outcome.maxMinutes() > 0 ? one(outcome.maxMinutesRule(), AppliedRule.MAX_MINUTES) : List.of();
            case WRONG_VEHICLE_TYPE, BOUNDARY_EXCEEDED -> List.of();
        };
    }

    private static List<AppliedRule> one(ZoneRule rule, String role) {
        return rule == null ? List.of() : List.of(AppliedRule.of(rule, role));
    }
}
