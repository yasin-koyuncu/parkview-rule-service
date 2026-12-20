package com.parkview.ruleengine.controller.internal;

import com.parkview.platform.domain.Place;
import com.parkview.platform.web.BadRequestException;
import com.parkview.ruleengine.service.price.PricePlan;
import com.parkview.ruleengine.service.price.PricePlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** Service-to-service API, authenticated with {@code X-Internal-Api-Key}; never routed by the gateway. */
@RestController
@RequestMapping("/internal/v1/price-plans")
@RequiredArgsConstructor
@Tag(name = "Internal", description = "Service-to-service endpoints (X-Internal-Api-Key)")
public class InternalPricePlanController {

    private final PricePlanService plans;

    @GetMapping
    @Operation(summary = "The price plan of a place for session-service (ADR 0045)",
            description = "The enabled rules that decide the stay at the place, in the order they are judged, with the currency, the time zone and the "
                    + "public holidays of the country for 400 days from the day of 'at'. Always answers 200: a place without rules gets an empty plan.")
    @ApiResponse(responseCode = "200", description = "The plan")
    @ApiResponse(responseCode = "400", description = "Neither siteId nor zoneId given")
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal API key")
    public PricePlan get(@RequestParam(required = false) String siteId, @RequestParam(required = false) String zoneId,
                         @RequestParam(required = false) Instant at) {
        if ((siteId == null || siteId.isBlank()) && (zoneId == null || zoneId.isBlank())) {
            throw BadRequestException.codedWithoutField("pricePlan.placeRequired", "siteId or zoneId is required");
        }
        return plans.planFor(Place.of(blankToNull(siteId), blankToNull(zoneId)), at);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
