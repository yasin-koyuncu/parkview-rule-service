package com.parkview.ruleengine.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "A permit granted to a plate")
public record PermitResponse(
        UUID id,
        @Schema(example = "ABC123") String plate,
        @Schema(description = "Registration country of the plate, ISO 3166-1 alpha-2 upper case (ADR 0025 D9)", example = "SE") String country,
        @Schema(example = "resident") String permitType,
        @Schema(description = "Site the permit is valid at; null means every site") String siteId,
        @Schema(description = "Zone the permit is valid in; null means the whole site (or every site)") String zoneId,
        @Schema(description = "Reserved parking: the one spot the permit covers; null means it is not tied to a spot") UUID spotId,
        Instant validFrom,
        @Schema(description = "End of validity (exclusive); null means unlimited") Instant validTo,
        String createdBy,
        Instant createdAt
) {
}
