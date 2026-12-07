package com.parkview.ruleengine.controller;

import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.service.violation.ViolationQueryService;
import com.parkview.ruleengine.service.violation.ViolationResolver;
import com.parkview.platform.web.ConflictException;
import com.parkview.platform.web.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.parkview.ruleengine.controller.WebTestSupport.token;
import static com.parkview.ruleengine.controller.WebTestSupport.user;
import static com.parkview.ruleengine.controller.WebTestSupport.userWith;
import static com.parkview.ruleengine.controller.WebTestSupport.userWithoutClaim;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ViolationController.class)
@PlatformWebSlice
@TestPropertySource(properties = {
        "parkview.security.issuer=http://issuer.test/auth/v1",
        "parkview.security.internal-api-key=" + WebTestSupport.INTERNAL_KEY})
class ViolationControllerTest {

    /** The access policy asks it for the site of a zone; the tests use zone ids that are their own site. */
    @MockitoBean
    ZoneDirectory zoneDirectory;

    private static final Instant T = Instant.parse("2026-10-09T10:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ViolationQueryService violationQuery;

    @MockitoBean
    ViolationResolver violationResolver;

    private Violation violation;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.when(zoneDirectory.siteOf(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> java.util.Optional.of(inv.getArgument(0)));
        violation = Violation.open(UUID.randomUUID(), "z1", "z1", "ABC123", null, ViolationType.WRONG_PERMIT, T, T.plusSeconds(600));
        ReflectionTestUtils.setField(violation, "id", UUID.randomUUID());
    }

    @Test
    void anonymousIsUnauthorizedWithProblemJson() throws Exception {
        mvc.perform(get("/api/v1/violations/zone/z1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void operatorReadsActiveViolationsOfOwnZoneWithTheSameJsonShapeAsBefore() throws Exception {
        when(violationQuery.activeByZone(eq("z1"), any()))
                .thenReturn(new PageImpl<>(List.of(violation), PageRequest.of(0, 100), 1));

        mvc.perform(get("/api/v1/violations/zone/z1").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1"))
                .andExpect(jsonPath("$[0].id").value(violation.getId().toString()))
                .andExpect(jsonPath("$[0].spotId").value(violation.getSpotId().toString()))
                .andExpect(jsonPath("$[0].zoneId").value("z1"))
                .andExpect(jsonPath("$[0].plate").value("ABC123"))
                .andExpect(jsonPath("$[0].violationType").value("WRONG_PERMIT"))
                .andExpect(jsonPath("$[0].detectedAt").value("2026-10-09T10:00:00Z"))
                .andExpect(jsonPath("$[0].graceUntil").value("2026-10-09T10:10:00Z"))
                .andExpect(jsonPath("$[0].resolvedAt").doesNotExist())
                .andExpect(jsonPath("$[0].fineId").doesNotExist());
    }

    @Test
    void zoneListIsForbiddenForOtherZonesAndForDrivers() throws Exception {
        mvc.perform(get("/api/v1/violations/zone/z2").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mvc.perform(get("/api/v1/violations/zone/z1").with(user("driver", List.of("ABC123"), List.of("z1"))))
                .andExpect(status().isForbidden());
        verify(violationQuery, never()).activeByZone(any(), any());
    }

    @Test
    void aSiteRemovedFromAnOperatorStopsWorkingWithoutANewToken() throws Exception {
        when(violationQuery.activeByZone(eq("z1"), any())).thenReturn(new PageImpl<>(List.of()));

        mvc.perform(get("/api/v1/violations/zone/z1").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk());
        // same subject and token claims, the directory now returns another site
        mvc.perform(get("/api/v1/violations/zone/z1").with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminMayReadAnyZone() throws Exception {
        when(violationQuery.activeByZone(eq("zX"), any())).thenReturn(new PageImpl<>(List.of()));

        mvc.perform(get("/api/v1/violations/zone/zX").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void pageSizeIsBounded() throws Exception {
        when(violationQuery.activeByZone(eq("z1"), any())).thenReturn(new PageImpl<>(List.of()));

        mvc.perform(get("/api/v1/violations/zone/z1?page=-3&size=100000").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk());

        verify(violationQuery).activeByZone(eq("z1"), org.mockito.ArgumentMatchers.argThat(
                (org.springframework.data.domain.Pageable p) -> p.getPageSize() == 500 && p.getPageNumber() == 0));
    }

    @Test
    void driverMayReadOnlyOwnPlateAndPlateIsNormalised() throws Exception {
        when(violationQuery.byPlate(eq("SE"), eq("ABC123"), any())).thenReturn(new PageImpl<>(List.of(violation)));

        mvc.perform(get("/api/v1/violations/plate/abc-123").with(user("driver", List.of("ABC 123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].plate").value("ABC123"));
        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
    }

    @Test
    void aDriverOwnsAPlateInItsCountryOnlyNotTheSameTextInAnother() throws Exception {
        when(violationQuery.byPlate(eq("NO"), eq("ABC123"), any())).thenReturn(new PageImpl<>(List.of()));
        when(violationQuery.byPlate(eq("SE"), eq("ABC123"), any())).thenReturn(new PageImpl<>(List.of(violation)));
        var swedishDriver = user("driver", List.of("ABC123"), List.of());
        var norwegianDriver = user("driver", List.of("NO:ABC123"), List.of());

        mvc.perform(get("/api/v1/violations/plate/ABC123?country=NO").with(swedishDriver)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/violations/plate/ABC123").with(norwegianDriver)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/violations/plate/ABC123?country=NO").with(norwegianDriver)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/violations/plate/ABC123").with(swedishDriver))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].country").value("SE"));
        verify(violationQuery, org.mockito.Mockito.times(1)).byPlate(eq("NO"), eq("ABC123"), any());
        verify(violationQuery, org.mockito.Mockito.times(1)).byPlate(eq("SE"), eq("ABC123"), any());
    }

    @Test
    void staffAsksForAPlateOfACountryAndAnInvalidCountryIsABadRequest() throws Exception {
        when(violationQuery.byPlate(eq("NO"), eq("AB12345"), any())).thenReturn(new PageImpl<>(List.of()));

        mvc.perform(get("/api/v1/violations/plate/ab-12345?country=NO").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/violations/plate/AB12345?country=NOR").with(user("admin", List.of(), List.of())))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(violationQuery, org.mockito.Mockito.times(1)).byPlate(eq("NO"), eq("AB12345"), any());
    }

    @Test
    void anAdminSeesEveryZoneOfAPlateButAnOperatorOnlyTheirOwn() throws Exception {
        when(violationQuery.byPlate(eq("SE"), eq("XYZ999"), any())).thenReturn(new PageImpl<>(List.of(violation)));
        // the violation of the plate is in z1; an operator of z2 is asked for z2 only and gets nothing
        when(violationQuery.byPlateInSites(eq("SE"), eq("XYZ999"), eq(List.of("z2")), any())).thenReturn(new PageImpl<>(List.of()));
        when(violationQuery.byPlateInSites(eq("SE"), eq("XYZ999"), eq(List.of("z1")), any())).thenReturn(new PageImpl<>(List.of(violation)));

        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].zoneId").value("z1"));
        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].zoneId").value("z1"));
        verify(violationQuery, org.mockito.Mockito.times(1)).byPlate(eq("SE"), eq("XYZ999"), any());
    }

    @Test
    void theSnapshotKeyOfAViolationIsForStaffWithViolationReadOnly() throws Exception {
        ReflectionTestUtils.setField(violation, "imagePath", "snapshots/1.jpg");
        when(violationQuery.byPlate(eq("SE"), eq("ABC123"), any())).thenReturn(new PageImpl<>(List.of(violation)));
        when(violationQuery.byPlateInSites(eq("SE"), eq("ABC123"), eq(List.of("z1")), any())).thenReturn(new PageImpl<>(List.of(violation)));
        when(violationQuery.activeByZone(eq("z1"), any())).thenReturn(new PageImpl<>(List.of(violation)));

        mvc.perform(get("/api/v1/violations/plate/ABC123").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].imagePath").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get("/api/v1/violations/plate/ABC123").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(jsonPath("$[0].imagePath").value("snapshots/1.jpg"));
        mvc.perform(get("/api/v1/violations/zone/z1").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(jsonPath("$[0].imagePath").value("snapshots/1.jpg"));
    }

    @Test
    void tokenWithoutAKnownRoleIsRejected() throws Exception {
        mvc.perform(get("/api/v1/violations/plate/ABC123").with(user("hacker", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
    }

    @Test
    void zoneListNeedsViolationReadAndTheZone() throws Exception {
        when(violationQuery.activeByZone(eq("z1"), any())).thenReturn(new PageImpl<>(List.of()));

        for (var allowed : List.of(userWith("operator", List.of("violation:read"), List.of(), List.of("z1")), user("operator", List.of(), List.of("z1")),
                token("admin", List.of("violation:read"), List.of(), List.of()))) {
            mvc.perform(get("/api/v1/violations/zone/z1").with(allowed)).andExpect(status().isOk());
        }
        for (var denied : List.of(userWith("operator", List.of("violation:resolve", "permit:manage"), List.of(), List.of("z1")),
                userWith("operator", List.of(), List.of(), List.of("z1")), userWithoutClaim("operator", List.of(), List.of("z1")),
                userWithoutClaim("admin", List.of(), List.of()), userWith("driver", List.of(), List.of("ABC123"), List.of("z1")))) {
            mvc.perform(get("/api/v1/violations/zone/z1").with(denied)).andExpect(status().isForbidden());
        }
        // the permission does not widen the zone scope
        mvc.perform(get("/api/v1/violations/zone/z2").with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void plateListAcceptsDriversAndHoldersOfViolationReadOnly() throws Exception {
        when(violationQuery.byPlate(eq("SE"), eq("XYZ999"), any())).thenReturn(new PageImpl<>(List.of()));
        when(violationQuery.byPlate(eq("SE"), eq("ABC123"), any())).thenReturn(new PageImpl<>(List.of()));
        when(violationQuery.byPlateInSites(eq("SE"), eq("XYZ999"), any(), any())).thenReturn(new PageImpl<>(List.of()));

        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(userWith("operator", List.of("violation:read"), List.of(), List.of("z1"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(token("admin", List.of("violation:read"), List.of(), List.of())))
                .andExpect(status().isOk());
        for (var denied : List.of(userWith("operator", List.of("zone:read", "violation:resolve"), List.of(), List.of("z1")),
                userWith("operator", List.of(), List.of(), List.of("z1")), userWithoutClaim("operator", List.of(), List.of("z1")))) {
            mvc.perform(get("/api/v1/violations/plate/XYZ999").with(denied)).andExpect(status().isForbidden());
        }
        // a driver keeps the object-level check: own plates only, with or without a permissions claim
        mvc.perform(get("/api/v1/violations/plate/XYZ999").with(userWithoutClaim("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/violations/plate/ABC123").with(userWithoutClaim("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk());
    }

    @Test
    void resolveNeedsViolationResolveAndTheZone() throws Exception {
        when(violationQuery.get(violation.getId())).thenReturn(violation);

        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId())
                        .with(userWith("operator", List.of("violation:resolve"), List.of(), List.of("z1"))))
                .andExpect(status().isNoContent());
        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId())
                        .with(token("admin", List.of("violation:resolve"), List.of(), List.of())))
                .andExpect(status().isNoContent());
        verify(violationResolver, org.mockito.Mockito.times(2)).resolveManually(violation.getId());

        for (var denied : List.of(userWith("operator", List.of("violation:read", "zone:read"), List.of(), List.of("z1")),
                userWith("operator", List.of(), List.of(), List.of("z1")), userWithoutClaim("operator", List.of(), List.of("z1")),
                userWithoutClaim("admin", List.of(), List.of()),
                userWith("operator", List.of("violation:resolve"), List.of(), List.of("z2")))) {
            mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId()).with(denied)).andExpect(status().isForbidden());
        }
        verify(violationResolver, org.mockito.Mockito.times(2)).resolveManually(any());
    }

    @Test
    void operatorOfTheZoneCanResolve() throws Exception {
        when(violationQuery.get(violation.getId())).thenReturn(violation);

        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isNoContent());

        verify(violationResolver).resolveManually(violation.getId());
    }

    @Test
    void resolveIsForbiddenForOtherZonesAndDrivers() throws Exception {
        when(violationQuery.get(violation.getId())).thenReturn(violation);

        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId()).with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId()).with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId()))
                .andExpect(status().isUnauthorized());

        verify(violationResolver, never()).resolveManually(any());
    }

    @Test
    void resolveOfAnUnknownViolationIsNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        when(violationQuery.get(id)).thenThrow(new ResourceNotFoundException("Violation", id));

        mvc.perform(patch("/api/v1/violations/{id}/resolve", id).with(user("admin", List.of(), List.of())))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void resolveOfAFinedViolationIsAConflict() throws Exception {
        when(violationQuery.get(violation.getId())).thenReturn(violation);
        doThrow(new ConflictException("A fine has already been issued for this violation"))
                .when(violationResolver).resolveManually(violation.getId());

        mvc.perform(patch("/api/v1/violations/{id}/resolve", violation.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isConflict());
    }

    @Test
    void malformedIdIsABadRequestNotAServerError() throws Exception {
        mvc.perform(patch("/api/v1/violations/not-a-uuid/resolve").with(user("admin", List.of(), List.of())))
                .andExpect(status().isBadRequest());
    }
}
