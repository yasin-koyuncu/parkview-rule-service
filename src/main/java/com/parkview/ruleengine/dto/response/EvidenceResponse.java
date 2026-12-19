package com.parkview.ruleengine.dto.response;

import com.parkview.ruleengine.domain.value.AppliedRule;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The evidence of a fine for operators: everything that was recorded when it was issued, or the fact that nothing was. */
@Schema(description = "Frozen evidence of a fine, or {recorded:false} for a fine issued before evidence was recorded",
        oneOf = {EvidenceResponse.Recorded.class, EvidenceResponse.NotRecorded.class})
public sealed interface EvidenceResponse {

    boolean recorded();

    UUID fineId();

    @Schema(name = "EvidenceRecorded")
    record Recorded(
            boolean recorded,
            UUID fineId,
            String plate,
            @Schema(description = "Registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9)", example = "SE") String country,
            @Schema(description = "Null for a fine at a spot without a zone") String zoneId,
            String zoneAddress,
            String siteId,
            String siteAddress,
            UUID spotId,
            String spotNumber,
            @Schema(description = "Upper-case violation type", example = "OVERSTAY") String violationType,
            @Schema(description = "Plain-language text of the rule that applied; fixed when the fine was issued") String ruleSummary,
            @Schema(description = "The rule or rules that decided it as data, as they were when the violation was opened (a copy; ruleId is the id in mapping-service, "
                    + "see the rule history of the site). Empty when no rule decided it (the spot type, the zone, the spot's own limit); null for evidence recorded before this existed")
            List<AppliedRule> appliedRules,
            int graceMinutes,
            Instant violationDetectedAt,
            Instant graceExpiredAt,
            Instant issuedAt,
            @Schema(description = "Lowest detector confidence among the detections involved; null when none had one") BigDecimal minConfidence,
            @Schema(description = "How the decision was taken", allowableValues = {"automatic"}) String decisionBasis,
            @Schema(description = "Ids of the detections involved (ingestion-service)") List<String> detectionIds,
            @Schema(description = "Storage keys of the camera snapshots, like imagePath of a fine; they can show other people's cars")
            List<String> imagePaths
    ) implements EvidenceResponse {
    }

    @Schema(name = "EvidenceNotRecorded")
    record NotRecorded(boolean recorded, UUID fineId) implements EvidenceResponse {
    }
}
