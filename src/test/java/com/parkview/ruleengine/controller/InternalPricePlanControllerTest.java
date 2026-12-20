package com.parkview.ruleengine.controller;

import com.parkview.platform.domain.Place;
import com.parkview.platform.security.servlet.InternalApiKeyFilter;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.controller.internal.InternalPricePlanController;
import com.parkview.ruleengine.service.price.PricePlan;
import com.parkview.ruleengine.service.price.PricePlanService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static com.parkview.ruleengine.controller.WebTestSupport.INTERNAL_KEY;
import static com.parkview.ruleengine.controller.WebTestSupport.OPS_KEY;
import static com.parkview.ruleengine.controller.WebTestSupport.PREVIOUS_KEY;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(InternalPricePlanController.class)
@PlatformWebSlice
@TestPropertySource(properties = {
        "parkview.security.issuer=http://issuer.test/auth/v1",
        "parkview.security.internal-api-key=" + INTERNAL_KEY,
        "parkview.security.internal-api-key-previous=" + PREVIOUS_KEY,
        "parkview.security.ops-api-key=" + OPS_KEY})
class InternalPricePlanControllerTest {

    @MockitoBean
    ZoneDirectory zoneDirectory;

    @MockitoBean
    PricePlanService plans;

    @Autowired
    MockMvc mvc;

    private static PricePlan plan() {
        return new PricePlan(1, "SEK", "Europe/Stockholm", 60, List.of("2026-12-25"), java.util.Map.of("2026-12-25", "HOLIDAY"), true, List.of(new PricePlan.Rule(
                "11111111-2222-3333-4444-555555555555", "ZONE", 100, List.of(1, 2, 3, 4, 5), List.of("WEEKDAY"), true, "08:00", "18:00", "ARRIVAL",
                List.of(new PricePlan.Stage(120, "DISC", null), new PricePlan.Stage(null, "FEE", new BigDecimal("15"))), null, new BigDecimal("120.00"))));
    }

    @Test
    void returnsThePlanOfThePlaceAtTheMomentOfTheStart() throws Exception {
        Instant at = Instant.parse("2026-12-11T09:00:00Z");
        when(plans.planFor(Place.of("site-1", "z1"), at)).thenReturn(plan());

        mvc.perform(get("/internal/v1/price-plans").param("siteId", "site-1").param("zoneId", "z1").param("at", at.toString())
                        .header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.currency").value("SEK"))
                .andExpect(jsonPath("$.timezone").value("Europe/Stockholm"))
                .andExpect(jsonPath("$.unitSeconds").value(60))
                .andExpect(jsonPath("$.pricedByStages").value(true))
                .andExpect(jsonPath("$.holidays[0]").value("2026-12-25"))
                .andExpect(jsonPath("$.dayTypes['2026-12-25']").value("HOLIDAY"))
                .andExpect(jsonPath("$.rules[0].level").value("ZONE"))
                .andExpect(jsonPath("$.rules[0].stages[0].kind").value("DISC"))
                .andExpect(jsonPath("$.rules[0].stages[1].pricePerHour").value(15))
                .andExpect(jsonPath("$.rules[0].dailyCap").value(120.0));
    }

    @Test
    void aPlaceWithoutAZoneIsAskedForByItsSiteAndNowIsTheDefaultMoment() throws Exception {
        when(plans.planFor(Place.of("site-1", null), null)).thenReturn(plan());

        mvc.perform(get("/internal/v1/price-plans").param("siteId", "site-1").header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isOk());

        verify(plans).planFor(Place.of("site-1", null), null);
    }

    @Test
    void neitherSiteNorZoneIsABadRequestWithACode() throws Exception {
        mvc.perform(get("/internal/v1/price-plans").header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("pricePlan.placeRequired"));

        verifyNoInteractions(plans);
    }

    @Test
    void withoutTheInternalKeyItIsRefused() throws Exception {
        mvc.perform(get("/internal/v1/price-plans").param("siteId", "site-1"))
                .andExpect(status().isUnauthorized());

        verify(plans, never()).planFor(Place.of("site-1", null), null);
    }
}
