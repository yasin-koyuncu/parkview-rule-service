package com.parkview.ruleengine.domain.value;

import java.math.BigDecimal;
import java.util.List;

/**
 * One stage of the stay of a rule (ADR 0044), for example "disc, 120 minutes", then "fee, 15 per hour". Validated by mapping-service, which owns
 * the rules; this service only reads them.
 *
 * @param minutes      length of the stage, null for the last stage (which has no end)
 * @param kind         what applies during the stage
 * @param pricePerHour major units per hour, for {@link Kind#FEE} only (not used by stage 1)
 */
public record RuleStage(Integer minutes, Kind kind, BigDecimal pricePerHour) {

    public enum Kind {
        /** Parking is free. */
        FREE,
        /** Parking is free with a parking disc. */
        DISC,
        /** Parking is charged. */
        FEE,
        /** Parking is not allowed any more: the end of the stay limit. Only as the last stage. */
        OVER
    }

    /**
     * The stay limit the stages define: the sum of the lengths before a final {@link Kind#OVER} stage, null (no limit) when the last stage is
     * not {@code OVER}. Null or empty stages define no limit either.
     */
    public static Integer derivedLimit(List<RuleStage> stages) {
        if (stages == null || stages.isEmpty() || stages.get(stages.size() - 1).kind() != Kind.OVER) {
            return null;
        }
        return stages.subList(0, stages.size() - 1).stream()
                .map(RuleStage::minutes)
                .filter(m -> m != null)
                .mapToInt(Integer::intValue)
                .sum();
    }
}
