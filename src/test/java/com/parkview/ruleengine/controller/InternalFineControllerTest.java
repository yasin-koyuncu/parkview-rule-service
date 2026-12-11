package com.parkview.ruleengine.controller;

import com.parkview.ruleengine.controller.internal.InternalFineController;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.platform.security.servlet.InternalApiKeyFilter;
import com.parkview.ruleengine.service.fine.FineAddress;
import com.parkview.ruleengine.service.fine.FineQueryService;
import com.parkview.platform.web.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.parkview.ruleengine.controller.WebTestSupport.INTERNAL_KEY;
import static com.parkview.ruleengine.controller.WebTestSupport.OPS_KEY;
import static com.parkview.ruleengine.controller.WebTestSupport.PREVIOUS_KEY;
import static com.parkview.ruleengine.controller.WebTestSupport.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(InternalFineController.class)
@PlatformWebSlice
@TestPropertySource(properties = {
        "parkview.security.issuer=http://issuer.test/auth/v1",
        "parkview.security.internal-api-key=" + INTERNAL_KEY,
        "parkview.security.internal-api-key-previous=" + PREVIOUS_KEY,
        "parkview.security.ops-api-key=" + OPS_KEY})
class InternalFineControllerTest {

    /** The access policy asks it for the site of a zone; the tests use zone ids that are their own site. */
    @MockitoBean
    ZoneDirectory zoneDirectory;

    @Autowired
    MockMvc mvc;

    @MockitoBean
    FineQueryService fineService;

    @MockitoBean
    FineAddress fineAddress;

    @BeforeEach
    void unknownPlaceByDefault() {
        when(fineAddress.of(any())).thenReturn(new FineAddress.Place(null, null));
    }

    private Fine fine() {
        Instant t = Instant.parse("2026-10-09T10:00:00Z");
        Violation v = Violation.open(UUID.randomUUID(), "z1", "z1", "ABC123", null, ViolationType.WRONG_PERMIT, t, t);
        Fine fine = Fine.issue(v, new BigDecimal("700"), "SEK", UUID.fromString("7d0c2a56-6b53-4d4e-9a0c-0f9d1f4f4e11"), t);
        ReflectionTestUtils.setField(fine, "id", UUID.fromString("11111111-2222-3333-4444-555555555555"));
        return fine;
    }

    @Test
    void returnsTheFineForTheInternalKey() throws Exception {
        Fine fine = fine();
        when(fineService.get(fine.getId())).thenReturn(fine);
        when(fineAddress.of(fine)).thenReturn(new FineAddress.Place("Storgatan 1", "Huddinge sjukhusområde"));

        mvc.perform(get("/internal/v1/fines/{id}", fine.getId()).header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("11111111-2222-3333-4444-555555555555"))
                .andExpect(jsonPath("$.plate").value("ABC123"))
                .andExpect(jsonPath("$.userId").value("7d0c2a56-6b53-4d4e-9a0c-0f9d1f4f4e11"))
                .andExpect(jsonPath("$.zoneId").value("z1"))
                // payment-service lets an operator pay a fine only at one of their sites
                .andExpect(jsonPath("$.siteId").value("z1"))
                .andExpect(jsonPath("$.amount").value(700.0))
                .andExpect(jsonPath("$.currency").value("SEK"))
                .andExpect(jsonPath("$.amountSek").doesNotExist())
                .andExpect(jsonPath("$.paid").value(false))
                .andExpect(jsonPath("$.voided").value(false))
                .andExpect(jsonPath("$.disputed").value(false))
                .andExpect(jsonPath("$.country").value("SE"))
                .andExpect(jsonPath("$.issuedAt").exists())
                .andExpect(jsonPath("$.address").value("Storgatan 1"))
                .andExpect(jsonPath("$.siteName").value("Huddinge sjukhusområde"))
                .andExpect(jsonPath("$.length()").value(14));
    }

    @Test
    void aFineAtASpotWithoutAZoneStillNamesItsSite() throws Exception {
        Instant t = Instant.parse("2026-10-09T10:00:00Z");
        Violation v = Violation.open(UUID.randomUUID(), "site-1", null, "ABC123", null, ViolationType.NO_PARKING, t, t);
        Fine fine = Fine.issue(v, new BigDecimal("900"), "SEK", null, t);
        ReflectionTestUtils.setField(fine, "id", UUID.randomUUID());
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/internal/v1/fines/{id}", fine.getId()).header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zoneId").doesNotExist())
                .andExpect(jsonPath("$.siteId").value("site-1"));
    }

    @Test
    void aFineUnderDisputeIsFlaggedSoThatPaymentServiceRefusesToStartAPayment() throws Exception {
        Fine fine = fine();
        when(fineService.get(fine.getId())).thenReturn(fine);
        when(fineService.isDisputed(fine.getId())).thenReturn(true);

        mvc.perform(get("/internal/v1/fines/{id}", fine.getId()).header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disputed").value(true))
                .andExpect(jsonPath("$.paid").value(false))
                .andExpect(jsonPath("$.voided").value(false))
                .andExpect(jsonPath("$.amount").value(700.0));
    }

    @Test
    void aVoidedFineIsFlaggedSoThatPaymentServiceRefusesToChargeIt() throws Exception {
        Fine fine = fine();
        fine.voidFine(Instant.parse("2026-10-09T11:00:00Z"), "misread plate", UUID.randomUUID());
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/internal/v1/fines/{id}", fine.getId()).header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voided").value(true))
                .andExpect(jsonPath("$.paid").value(false))
                // the amount rule stays: always the stored amount
                .andExpect(jsonPath("$.amount").value(700.0))
                .andExpect(jsonPath("$.voidReason").doesNotExist());
    }

    @Test
    void rejectsMissingOrWrongKeyAndUserTokens() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(get("/internal/v1/fines/{id}", id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/v1/fines/{id}", id).header(InternalApiKeyFilter.HEADER, "wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/v1/fines/{id}", id).with(user("admin", List.of(), List.of())))
                .andExpect(status().isForbidden());
    }

    @Test
    void thePreviousKeyIsAcceptedDuringARotation() throws Exception {
        Fine fine = fine();
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/internal/v1/fines/{id}", fine.getId()).header(InternalApiKeyFilter.HEADER, PREVIOUS_KEY))
                .andExpect(status().isOk());
    }

    @Test
    void theOpsKeyOpensOnlyTheOperationsEndpoints() throws Exception {
        UUID id = UUID.randomUUID();

        // not the internal API, and the internal key does not open the operations endpoints
        mvc.perform(get("/internal/v1/fines/{id}", id).header(InternalApiKeyFilter.HEADER, OPS_KEY))
                .andExpect(status().isForbidden());
        mvc.perform(get("/actuator/prometheus").header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/retention/status").header(InternalApiKeyFilter.HEADER, PREVIOUS_KEY))
                .andExpect(status().isForbidden());
        // authorised: the web slice has no such endpoint, so the answer is a 404 and not a 401 or 403
        mvc.perform(get("/actuator/prometheus").header(InternalApiKeyFilter.HEADER, OPS_KEY))
                .andExpect(status().isNotFound());
        mvc.perform(get("/internal/v1/retention/status").header(InternalApiKeyFilter.HEADER, OPS_KEY))
                .andExpect(status().isNotFound());
    }

    @Test
    void unknownFineIsNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        when(fineService.get(id)).thenThrow(new ResourceNotFoundException("Fine", id));

        mvc.perform(get("/internal/v1/fines/{id}", id).header(InternalApiKeyFilter.HEADER, INTERNAL_KEY))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }
}
