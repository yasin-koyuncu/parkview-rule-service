package com.parkview.ruleengine.controller;

import com.parkview.ruleengine.domain.type.DisputeStatus;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.type.PaidMethod;
import com.parkview.ruleengine.repository.FineRepository;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.service.fine.FineQueryService;
import com.parkview.ruleengine.service.fine.FineSearch;
import com.parkview.platform.web.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.parkview.ruleengine.controller.WebTestSupport.token;
import static com.parkview.ruleengine.controller.WebTestSupport.user;
import static com.parkview.ruleengine.controller.WebTestSupport.userWith;
import static com.parkview.ruleengine.controller.WebTestSupport.userWithoutClaim;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(FineController.class)
@PlatformWebSlice
@TestPropertySource(properties = {
        "parkview.security.issuer=http://issuer.test/auth/v1",
        "parkview.security.internal-api-key=" + WebTestSupport.INTERNAL_KEY})
class FineControllerTest {

    /** The access policy asks it for the site of a zone; the tests use zone ids that are their own site. */
    @MockitoBean
    ZoneDirectory zoneDirectory;

    private static final Instant T = Instant.parse("2026-10-09T10:00:00Z");
    private static final UUID OWNER = UUID.fromString("7d0c2a56-6b53-4d4e-9a0c-0f9d1f4f4e11");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    FineQueryService fineService;

    private Fine fine;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.when(zoneDirectory.siteOf(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> java.util.Optional.of(inv.getArgument(0)));
        Violation violation = Violation.open(UUID.randomUUID(), "z1", "z1", "ABC123", OWNER, ViolationType.WRONG_PERMIT, T, T);
        fine = Fine.issue(violation, new BigDecimal("700"), "SEK", OWNER, T);
        ReflectionTestUtils.setField(fine, "id", UUID.fromString("11111111-2222-3333-4444-555555555555"));
        ReflectionTestUtils.setField(fine, "imagePath", "fines/1.jpg");
    }

    private static PageImpl<Fine> page(Fine... fines) {
        return new PageImpl<>(List.of(fines), PageRequest.of(0, 100), fines.length);
    }

    // ---- JSON shape ----

    @Test
    void fineJsonHasExactlyTheDocumentedFieldsAndNeverTheOwner() throws Exception {
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page(fine));

        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].id").value("11111111-2222-3333-4444-555555555555"))
                .andExpect(jsonPath("$[0].plate").value("ABC123"))
                .andExpect(jsonPath("$[0].zoneId").value("z1"))
                .andExpect(jsonPath("$[0].reason").value("wrong_permit"))
                .andExpect(jsonPath("$[0].amount").value(700.0))
                .andExpect(jsonPath("$[0].currency").value("SEK"))
                .andExpect(jsonPath("$[0].issuedAt").value("2026-10-09T10:00:00Z"))
                .andExpect(jsonPath("$[0].paid").value(false))
                .andExpect(jsonPath("$[0].imagePath").value(nullValue()))
                .andExpect(jsonPath("$[0].paidAt").value(nullValue()))
                .andExpect(jsonPath("$[0].voided").value(false))
                .andExpect(jsonPath("$[0].voidedAt").value(nullValue()))
                .andExpect(jsonPath("$[0].disputed").value(false))
                .andExpect(jsonPath("$[0].disputeStatus").value(nullValue()))
                .andExpect(jsonPath("$[0].userId").doesNotExist())
                .andExpect(jsonPath("$[0].country").value("SE"))
                .andExpect(jsonPath("$[0].length()").value(16));
    }

    @Test
    void listItemsCarryTheDisputeStateOfTheirFine() throws Exception {
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page(fine));
        when(fineService.disputeStatusesOf(any())).thenReturn(Map.of(fine.getId(), DisputeStatus.OPEN));

        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].disputed").value(true))
                .andExpect(jsonPath("$[0].disputeStatus").value("open"));
    }

    @Test
    void aDecidedDisputeIsReportedWithItsStatusButIsNoLongerADisputedFine() throws Exception {
        when(fineService.get(fine.getId())).thenReturn(fine);
        when(fineService.disputeStatusOf(fine.getId())).thenReturn(DisputeStatus.UPHELD);

        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disputed").value(false))
                .andExpect(jsonPath("$.disputeStatus").value("upheld"));
    }

    @Test
    void singleFineHasTheSameShape() throws Exception {
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("wrong_permit"))
                .andExpect(jsonPath("$.userId").doesNotExist())
                .andExpect(jsonPath("$.country").value("SE"))
                .andExpect(jsonPath("$.length()").value(16));
    }

    // ---- GET /plate/{plate} ----

    @Test
    void anonymousIsUnauthorizedWithProblemJson() throws Exception {
        for (String url : List.of("/api/v1/fines/plate/ABC123", "/api/v1/fines/zone/z1", "/api/v1/fines/" + UUID.randomUUID())) {
            mvc.perform(get(url))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        }
    }

    @Test
    void driverReadsOwnPlateWhichIsNormalisedAndNeverAnotherOne() throws Exception {
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page(fine));

        mvc.perform(get("/api/v1/fines/plate/abc-123").with(user("driver", List.of("ABC 123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].plate").value("ABC123"));
        mvc.perform(get("/api/v1/fines/plate/XYZ999").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mvc.perform(get("/api/v1/fines/plate/XYZ999").with(userWithoutClaim("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        verify(fineService, never()).byPlate(eq("SE"), eq("XYZ999"), eq(false), any());
    }

    @Test
    void aDriverOwnsAPlateInItsCountryOnlyNotTheSameTextInAnother() throws Exception {
        when(fineService.byPlate(eq("NO"), eq("ABC123"), eq(false), any())).thenReturn(page());
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page(fine));
        var swedishDriver = user("driver", List.of("ABC123"), List.of());
        var norwegianDriver = user("driver", List.of("NO:ABC123"), List.of());

        // the Swedish ABC123 is not the Norwegian one, and the other way round; no country means SE
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=NO").with(swedishDriver)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/plate/ABC123").with(norwegianDriver)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=SE").with(norwegianDriver)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=NO").with(norwegianDriver)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=SE").with(swedishDriver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].country").value("SE"));
        verify(fineService, times(1)).byPlate(eq("NO"), eq("ABC123"), eq(false), any());
        verify(fineService, times(1)).byPlate(eq("SE"), eq("ABC123"), eq(false), any());
    }

    @Test
    void aPlateThatIsInTheListOfADriverWithTwoCountriesIsReadInBoth() throws Exception {
        when(fineService.byPlate(any(), eq("ABC123"), eq(false), any())).thenReturn(page());
        var driver = user("driver", List.of("ABC123", "NO:ABC123"), List.of());

        mvc.perform(get("/api/v1/fines/plate/ABC123").with(driver)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=NO").with(driver)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=DK").with(driver)).andExpect(status().isForbidden());
    }

    @Test
    void staffAsksForAPlateOfACountryAndGetsThatCountrysFines() throws Exception {
        when(fineService.byPlate(eq("NO"), eq("AB12345"), eq(false), any())).thenReturn(page());
        when(fineService.byPlateInSites(eq("NO"), eq("AB12345"), eq(false), eq(List.of("z1")), any())).thenReturn(page());

        mvc.perform(get("/api/v1/fines/plate/ab-12345?country=NO").with(user("admin", List.of(), List.of()))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/AB12345?country=NO").with(user("operator", List.of(), List.of("z1")))).andExpect(status().isOk());

        verify(fineService).byPlate(eq("NO"), eq("AB12345"), eq(false), any());
        verify(fineService).byPlateInSites(eq("NO"), eq("AB12345"), eq(false), eq(List.of("z1")), any());
    }

    @Test
    void aCountryThatIsNoCountryCodeIsABadRequest() throws Exception {
        for (String bad : List.of("NOR", "N", "1A", "S-")) {
            mvc.perform(get("/api/v1/fines/plate/ABC123?country=" + bad).with(user("admin", List.of(), List.of())))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        }
        verify(fineService, never()).byPlate(any(), any(), anyBoolean(), any());
    }

    @Test
    void aLowerCaseCountryIsReadAsUpperCaseAndABlankOneAsSE() throws Exception {
        when(fineService.byPlate(any(), eq("ABC123"), eq(false), any())).thenReturn(page());

        mvc.perform(get("/api/v1/fines/plate/ABC123?country=no").with(user("admin", List.of(), List.of()))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?country=").with(user("admin", List.of(), List.of()))).andExpect(status().isOk());

        verify(fineService).byPlate(eq("NO"), eq("ABC123"), eq(false), any());
        verify(fineService).byPlate(eq("SE"), eq("ABC123"), eq(false), any());
    }

    @Test
    void staffWithViolationReadMayAskForAnyPlateButOperatorsOnlySeeTheirZones() throws Exception {
        when(fineService.byPlate(eq("SE"), eq("XYZ999"), eq(false), any())).thenReturn(page());
        when(fineService.byPlateInSites(eq("SE"), eq("XYZ999"), eq(false), eq(List.of("z1")), any())).thenReturn(page());

        for (var allowed : List.of(user("admin", List.of(), List.of()), token("admin", List.of("violation:read"), List.of(), List.of()))) {
            mvc.perform(get("/api/v1/fines/plate/XYZ999").with(allowed)).andExpect(status().isOk());
        }
        for (var allowed : List.of(user("operator", List.of(), List.of("z1")),
                userWith("operator", List.of("violation:read"), List.of(), List.of("z1")))) {
            mvc.perform(get("/api/v1/fines/plate/XYZ999").with(allowed)).andExpect(status().isOk());
        }
        verify(fineService, times(2)).byPlate(eq("SE"), eq("XYZ999"), eq(false), any());
        verify(fineService, times(2)).byPlateInSites(eq("SE"), eq("XYZ999"), eq(false), eq(List.of("z1")), any());
    }

    @Test
    void anOperatorOfAnotherZoneAsksForAPlateWithAFineElsewhereAndGetsNothing() throws Exception {
        // the service is asked for the zones of the caller only; the fine of zone z1 is not among the answer
        when(fineService.byPlateInSites(eq("SE"), eq("ABC123"), eq(false), eq(List.of("z2")), any())).thenReturn(page());
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page(fine));

        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "0"))
                .andExpect(content().json("[]"));
        verify(fineService, never()).byPlate(any(), any(), anyBoolean(), any());
        // an operator without zones is limited to none
        when(fineService.byPlateInSites(eq("SE"), eq("ABC123"), eq(false), eq(List.of()), any())).thenReturn(page());
        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("operator", List.of(), List.of())))
                .andExpect(status().isOk());
        verify(fineService).byPlateInSites(eq("SE"), eq("ABC123"), eq(false), eq(List.of()), any());
    }

    @Test
    void theSnapshotKeyIsForCallersWithViolationReadAndNeverForDrivers() throws Exception {
        when(fineService.byPlateInSites(eq("SE"), eq("ABC123"), eq(false), eq(List.of("z1")), any())).thenReturn(page(fine));
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page(fine));
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(jsonPath("$[0].imagePath").value("fines/1.jpg"));
        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(jsonPath("$[0].imagePath").value(nullValue()));
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(jsonPath("$.imagePath").value("fines/1.jpg"));
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imagePath").value(nullValue()));
    }

    @Test
    void staffWithoutViolationReadAndUnknownRolesAreForbiddenOnThePlateList() throws Exception {
        for (var denied : List.of(userWith("operator", List.of("zone:read", "violation:resolve"), List.of(), List.of("z1")),
                userWith("operator", List.of(), List.of(), List.of("z1")), userWithoutClaim("operator", List.of(), List.of("z1")),
                userWithoutClaim("admin", List.of(), List.of()), user("hacker", List.of("ABC123"), List.of()))) {
            mvc.perform(get("/api/v1/fines/plate/ABC123").with(denied)).andExpect(status().isForbidden());
        }
        verify(fineService, never()).byPlate(any(), any(), anyBoolean(), any());
        verify(fineService, never()).byPlateInSites(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    void plateListIsNewestFirstAndBounded() throws Exception {
        when(fineService.byPlate(eq("SE"), eq("ABC123"), eq(false), any())).thenReturn(page());

        mvc.perform(get("/api/v1/fines/plate/ABC123?page=-3&size=100000").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?size=0").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());

        verify(fineService).byPlate(eq("SE"), eq("ABC123"), eq(false), argThat((Pageable p) -> p.getPageSize() == 500 && p.getPageNumber() == 0
                && p.getSort().getOrderFor("issuedAt").isDescending()));
        verify(fineService).byPlate(eq("SE"), eq("ABC123"), eq(false), argThat((Pageable p) -> p.getPageSize() == 1));
        verify(fineService).byPlate(eq("SE"), eq("ABC123"), eq(false), argThat((Pageable p) -> p.getPageSize() == 100));
    }

    @Test
    void paidAndVoidedStateIsPartOfTheJson() throws Exception {
        Fine paid = Fine.issue(Violation.open(UUID.randomUUID(), "z1", "z1", "ABC123", OWNER, ViolationType.NO_PARKING, T, T),
                new BigDecimal("900"), "SEK", OWNER, T);
        paid.markPaid(T.plusSeconds(60), PaidMethod.CASH, null);
        Fine voided = Fine.issue(Violation.open(UUID.randomUUID(), "z1", "z1", "ABC123", OWNER, ViolationType.NO_PARKING, T, T),
                new BigDecimal("900"), "SEK", OWNER, T);
        voided.voidFine(T.plusSeconds(120), "misread plate", null);
        when(fineService.byPlateInSites(eq("SE"), eq("ABC123"), eq(true), eq(List.of("z1")), any())).thenReturn(page(paid, voided));

        mvc.perform(get("/api/v1/fines/plate/ABC123?includeVoided=true").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].paid").value(true))
                .andExpect(jsonPath("$[0].paidAt").value("2026-10-09T10:01:00Z"))
                .andExpect(jsonPath("$[0].voided").value(false))
                .andExpect(jsonPath("$[1].voided").value(true))
                .andExpect(jsonPath("$[1].voidedAt").value("2026-10-09T10:02:00Z"))
                .andExpect(jsonPath("$[1].voidReason").doesNotExist())
                .andExpect(jsonPath("$[1].voidedBy").doesNotExist());
    }

    // ---- voided fines ----

    @Test
    void plateListLeavesOutVoidedFinesUnlessStaffAsksForThem() throws Exception {
        when(fineService.byPlate(any(), any(), anyBoolean(), any())).thenReturn(page());
        when(fineService.byPlateInSites(any(), any(), anyBoolean(), any(), any())).thenReturn(page());

        mvc.perform(get("/api/v1/fines/plate/ABC123").with(user("operator", List.of(), List.of("z1")))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?includeVoided=true").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?includeVoided=true").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());
        // a driver can ask, the flag is ignored: drivers never see voided fines
        mvc.perform(get("/api/v1/fines/plate/ABC123?includeVoided=true").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/plate/ABC123?includeVoided=maybe").with(user("admin", List.of(), List.of())))
                .andExpect(status().isBadRequest());

        // default listing and the driver (flag ignored) leave voided fines out; both staff calls include them
        verify(fineService).byPlate(eq("SE"), eq("ABC123"), eq(false), any());                    // the driver
        verify(fineService).byPlate(eq("SE"), eq("ABC123"), eq(true), any());                     // the admin
        verify(fineService).byPlateInSites(eq("SE"), eq("ABC123"), eq(false), any(), any());      // operator, default listing
        verify(fineService).byPlateInSites(eq("SE"), eq("ABC123"), eq(true), any(), any());       // operator, asked for voided
    }

    @Test
    void zoneListPassesIncludeVoidedOnAndKeepsThePaidFilter() throws Exception {
        when(fineService.byZone(eq("z1"), any(), anyBoolean(), any())).thenReturn(page());
        var operator = user("operator", List.of(), List.of("z1"));

        mvc.perform(get("/api/v1/fines/zone/z1?includeVoided=true").with(operator)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/zone/z1?paid=false&includeVoided=true").with(operator)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/zone/z1?paid=false").with(operator)).andExpect(status().isOk());

        verify(fineService).byZone(eq("z1"), isNull(), eq(true), any());
        verify(fineService).byZone(eq("z1"), eq(false), eq(true), any());
        verify(fineService).byZone(eq("z1"), eq(false), eq(false), any());
    }

    @Test
    void aDriverGetsNotFoundForAVoidedFineEvenForTheirOwnPlateWhileStaffStillSeesIt() throws Exception {
        fine.voidFine(T.plusSeconds(60), "misread plate", null);
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        // someone else's voided fine is as invisible as an unknown one (no 403 that would confirm it exists)
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("driver", List.of("XYZ999"), List.of())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voided").value(true));
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
    }

    // ---- GET /zone/{zoneId} ----

    @Test
    void zoneListNeedsViolationReadAndTheZone() throws Exception {
        when(fineService.byZone(eq("z1"), isNull(), eq(false), any())).thenReturn(page(fine));

        // each caller has a subject of its own: the sites of a user are looked up by subject, so callers built together must not share one
        var allowedCallers = List.of(
                token("operator", WebTestSupport.permissionsOf("operator"), List.of(), List.of("z1"), "zone-caller-1"),
                token("admin", WebTestSupport.permissionsOf("admin"), List.of(), List.of(), "zone-caller-2"),
                token("operator", List.of("violation:read"), List.of(), List.of("z1"), "zone-caller-3"),
                token("admin", List.of("violation:read"), List.of(), List.of(), "zone-caller-4"));
        for (int i = 0; i < allowedCallers.size(); i++) {
            var result = mvc.perform(get("/api/v1/fines/zone/z1").with(allowedCallers.get(i))).andReturn().getResponse();
            org.assertj.core.api.Assertions.assertThat(result.getStatus()).as("allowed caller #%d: %s", i, result.getContentAsString()).isEqualTo(200);
            org.assertj.core.api.Assertions.assertThat(result.getHeader("X-Total-Count")).isEqualTo("1");
        }
        for (var denied : List.of(userWith("operator", List.of("violation:resolve", "permit:manage"), List.of(), List.of("z1")),
                userWith("operator", List.of(), List.of(), List.of("z1")), userWithoutClaim("operator", List.of(), List.of("z1")),
                userWithoutClaim("admin", List.of(), List.of()),
                user("driver", List.of("ABC123"), List.of("z1")))) {
            mvc.perform(get("/api/v1/fines/zone/z1").with(denied))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        }
    }

    // ---- the counts of many sites ----

    private record UnpaidRow(String getSiteId, String getCurrency, long getUnpaid, BigDecimal getAmount, Instant getOldestIssuedAt,
                             long getOldCount) implements FineRepository.UnpaidAtSite {
    }

    private static UnpaidRow row(String site, String currency, long unpaid, String amount, Instant oldest, long old) {
        return new UnpaidRow(site, currency, unpaid, new BigDecimal(amount), oldest, old);
    }

    @Test
    void anOperatorGetsTheUnpaidCountsOfTheOwnSitesAndAnAdminOfAll() throws Exception {
        when(fineService.unpaidPerSite(List.of("z1"), Instant.EPOCH))
                .thenReturn(List.of(row("z1", "NOK", 1, "900.00", T.plusSeconds(60), 0), row("z1", "SEK", 2, "1400.00", T, 0)));
        when(fineService.unpaidPerSite(isNull(), eq(Instant.EPOCH)))
                .thenReturn(List.of(row("z1", "SEK", 3, "2100", T, 0), row("z2", "SEK", 1, "700", T, 0)));

        mvc.perform(get("/api/v1/fines/site-summaries").with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].siteId").value("z1"))
                .andExpect(jsonPath("$[0].unpaid").value(3))
                .andExpect(jsonPath("$[0].oldestIssuedAt").value("2026-10-09T10:00:00Z"))
                .andExpect(jsonPath("$[0].amounts.length()").value(2))
                .andExpect(jsonPath("$[0].amounts[0].currency").value("NOK"))
                .andExpect(jsonPath("$[0].amounts[1].amount").value(1400.00))
                .andExpect(jsonPath("$[0].old").value(nullValue()));
        mvc.perform(get("/api/v1/fines/site-summaries").with(token("admin", List.of("violation:read"), List.of(), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void theOldFinesAreCountedWhenAMomentIsGiven() throws Exception {
        when(fineService.unpaidPerSite(List.of("z1"), T))
                .thenReturn(List.of(row("z1", "NOK", 1, "900", T, 1), row("z1", "SEK", 4, "2800", T, 2)));

        mvc.perform(get("/api/v1/fines/site-summaries?oldBefore=2026-10-09T10:00:00Z")
                        .with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].old").value(3));
    }

    @Test
    void theCountsOfManySitesNeedThePermission() throws Exception {
        for (var denied : List.of(userWith("operator", List.of("violation:resolve"), List.of(), List.of("z1")),
                userWithoutClaim("operator", List.of(), List.of("z1")), user("driver", List.of("ABC123"), List.of()))) {
            mvc.perform(get("/api/v1/fines/site-summaries").with(denied)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/fines/site-summaries")).andExpect(status().isUnauthorized());
        verify(fineService, never()).unpaidPerSite(any(), any());
    }

    // ---- the list across sites ----

    @Test
    void theListAcrossSitesIsOfTheOwnSitesForAnOperatorAndOfAllForAnAdmin() throws Exception {
        when(fineService.search(any(), any())).thenReturn(page(fine));

        mvc.perform(get("/api/v1/fines").with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].siteId").value("z1"))
                .andExpect(jsonPath("$[0].imagePath").value("fines/1.jpg"));
        mvc.perform(get("/api/v1/fines").with(token("admin", List.of("violation:read"), List.of(), List.of())))
                .andExpect(status().isOk());

        verify(fineService).search(eq(new FineSearch(List.of("z1"), null, null, null, false, null, null, null)),
                argThat((Pageable p) -> p.getPageSize() == 100 && p.getSort().getOrderFor("issuedAt").isDescending()));
        verify(fineService).search(eq(new FineSearch(null, null, null, null, false, null, null, null)), any());
    }

    @Test
    void theListAcrossSitesPassesEveryFilter() throws Exception {
        when(fineService.search(any(), any())).thenReturn(page());

        mvc.perform(get("/api/v1/fines?status=disputed&includeVoided=true&siteId=z1&zoneId=z9&reason=OVERSTAY&plate=NO AB"
                        + "&from=2026-10-01T00:00:00Z&to=2026-10-02T00:00:00Z&page=2&size=99999")
                        .with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1", "z2"))))
                .andExpect(status().isOk());

        verify(fineService).search(eq(new FineSearch(List.of("z1"), "z9", ViolationType.OVERSTAY, FineSearch.State.DISPUTED, true, "NO AB",
                        Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-02T00:00:00Z"))),
                argThat((Pageable p) -> p.getPageSize() == 500 && p.getPageNumber() == 2));
    }

    @Test
    void theListAcrossSitesRefusesAForeignSiteAndWrongValues() throws Exception {
        var operator = userWith("operator", List.of("violation:read"), List.of(), List.of("z1"));
        mvc.perform(get("/api/v1/fines?siteId=z1&siteId=z2").with(operator)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines?status=lost").with(operator)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/fines?reason=speeding").with(operator)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/fines?from=yesterday").with(operator)).andExpect(status().isBadRequest());
        verify(fineService, never()).search(any(), any());
    }

    @Test
    void theListAcrossSitesNeedsThePermission() throws Exception {
        for (var denied : List.of(userWith("operator", List.of("violation:resolve"), List.of(), List.of("z1")),
                userWithoutClaim("operator", List.of(), List.of("z1")), user("driver", List.of("ABC123"), List.of()))) {
            mvc.perform(get("/api/v1/fines").with(denied)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/fines")).andExpect(status().isUnauthorized());
        verify(fineService, never()).search(any(), any());
    }

    @Test
    void operatorCannotReadAnotherZoneEvenWithThePermission() throws Exception {
        mvc.perform(get("/api/v1/fines/zone/z2").with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/zone/z2").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
        verify(fineService, never()).byZone(any(), any(), anyBoolean(), any());
    }

    @Test
    void adminMayReadAnyZone() throws Exception {
        when(fineService.byZone(eq("zX"), isNull(), eq(false), any())).thenReturn(page());

        mvc.perform(get("/api/v1/fines/zone/zX").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void zoneListPassesThePaidFilterAndIsBounded() throws Exception {
        when(fineService.byZone(eq("z1"), any(), eq(false), any())).thenReturn(page());
        var operator = user("operator", List.of(), List.of("z1"));

        mvc.perform(get("/api/v1/fines/zone/z1?paid=true").with(operator)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/zone/z1?paid=false").with(operator)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/zone/z1?page=-1&size=99999").with(operator)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/zone/z1?paid=maybe").with(operator)).andExpect(status().isBadRequest());

        verify(fineService).byZone(eq("z1"), eq(true), eq(false), any());
        verify(fineService).byZone(eq("z1"), eq(false), eq(false), any());
        verify(fineService).byZone(eq("z1"), isNull(), eq(false), argThat((Pageable p) -> p.getPageSize() == 500 && p.getPageNumber() == 0
                && p.getSort().getOrderFor("issuedAt").isDescending()));
    }

    // ---- GET /{id} ----

    @Test
    void driverReadsOwnFineButNotSomeoneElsesAndOperatorsNeedTheZone() throws Exception {
        when(fineService.get(fine.getId())).thenReturn(fine);

        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(fine.getId().toString()));
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("driver", List.of("XYZ999"), List.of())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/{id}", fine.getId())
                        .with(userWith("operator", List.of("violation:resolve"), List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/fines/{id}", fine.getId()).with(userWithoutClaim("operator", List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void unknownFineIsNotFoundWithProblemJson() throws Exception {
        UUID id = UUID.randomUUID();
        when(fineService.get(id)).thenThrow(new ResourceNotFoundException("Fine", id));

        mvc.perform(get("/api/v1/fines/{id}", id).with(user("admin", List.of(), List.of())))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void malformedIdIsABadRequestNotAServerError() throws Exception {
        mvc.perform(get("/api/v1/fines/not-a-uuid").with(user("admin", List.of(), List.of())))
                .andExpect(status().isBadRequest());
    }
}
