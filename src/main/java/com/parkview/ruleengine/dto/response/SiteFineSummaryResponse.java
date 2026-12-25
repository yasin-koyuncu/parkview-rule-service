package com.parkview.ruleengine.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Schema(description = "The unpaid fines of one site")
public record SiteFineSummaryResponse(
        String siteId,
        @Schema(description = "Unpaid fines of the site, voided ones left out") long unpaid,
        @Schema(description = "When the oldest of them was issued") Instant oldestIssuedAt,
        @Schema(description = "What they are worth, one sum per currency; currencies are never added") List<Amount> amounts,
        @Schema(description = "How many of them were issued before oldBefore; null when it was not asked for") Long old
) {
    public record Amount(String currency, BigDecimal amount) {
    }
}
