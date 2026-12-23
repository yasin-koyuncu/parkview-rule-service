package com.parkview.ruleengine.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "The unpaid fines of one site")
public record SiteFineSummaryResponse(
        String siteId,
        @Schema(description = "Unpaid fines of the site, voided ones left out") long unpaid,
        @Schema(description = "When the oldest of them was issued") Instant oldestIssuedAt
) {
}
