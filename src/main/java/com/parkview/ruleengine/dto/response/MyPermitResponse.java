package com.parkview.ruleengine.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "A permit of one of the caller's own plates, with the place in words")
public record MyPermitResponse(
        UUID id,
        @Schema(example = "ABC123") String plate,
        @Schema(description = "Registration country of the plate, ISO 3166-1 alpha-2 upper case", example = "SE") String country,
        @Schema(example = "resident") String permitType,
        @Schema(description = "Site the permit is valid at; null means every site") String siteId,
        @Schema(description = "Zone the permit is valid in; null means the whole site (or every site)") String zoneId,
        @Schema(description = "The address of the zone, else of the site; null for a permit valid at every site") String place,
        @Schema(description = "Reserved parking: the one spot the permit covers; null means it is not tied to a spot") UUID spotId,
        @Schema(description = "The number of that spot as drivers know it (\"12\"); null without a spot, or when the spot has no number", example = "12") String spotLabel,
        Instant validFrom,
        @Schema(description = "End of validity (exclusive); null means unlimited") Instant validTo
) {
}
