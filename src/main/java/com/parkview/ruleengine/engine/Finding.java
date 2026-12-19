package com.parkview.ruleengine.engine;

import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.AppliedRule;

import java.util.List;

/**
 * The verdict of the rule engine for one observation: the violation and, in plain language, the rule that decided it
 * (kept with the violation and frozen into the evidence of the fine), together with the same rule as data.
 *
 * @param rules the rules that decided it, empty when none did (see {@link AppliedRules})
 */
public record Finding(ViolationType type, String ruleSummary, List<AppliedRule> rules) {

    public Finding {
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /** A finding without the rule as data. */
    public Finding(ViolationType type, String ruleSummary) {
        this(type, ruleSummary, List.of());
    }
}
