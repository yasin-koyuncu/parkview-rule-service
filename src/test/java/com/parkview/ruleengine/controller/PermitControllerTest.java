package com.parkview.ruleengine.controller;

import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.request.CreatePermitRequest;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.dto.response.MyPermitResponse;
import com.parkview.ruleengine.service.violation.MyPermitService;
import com.parkview.ruleengine.service.violation.PermitService;
import com.parkview.platform.web.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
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
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PermitController.class)
@PlatformWebSlice
@TestPropertySource(properties = {
        "parkview.security.issuer=http://issuer.test/auth/v1",
        "parkview.security.internal-api-key=" + WebTestSupport.INTERNAL_KEY})
class PermitControllerTest {

    /** The access policy asks it for the site of a zone; the tests use zone ids that are their own site. */
    @MockitoBean
    ZoneDirectory zoneDirectory;

    private static final Instant T = Instant.parse("2026-10-09T10:00:00Z");
    private static final String BODY = "{\"plate\":\"abc 123\",\"permitType\":\"resident\",\"zoneId\":\"z1\"}";
    private static final String GLOBAL_BODY = "{\"plate\":\"abc 123\",\"permitType\":\"resident\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PermitService permitService;

    @MockitoBean
    MyPermitService myPermitService;

    private PlatePermit zonePermit;
    private PlatePermit globalPermit;

    @BeforeEach
    void setUp() {
        zonePermit = permit("z1");
        globalPermit = permit(null);
        // a zone of its own site, as every zone from before sites; no zone and no site: every site
        when(permitService.siteOf(any(CreatePermitRequest.class))).thenAnswer(inv -> {
            CreatePermitRequest r = inv.getArgument(0);
            return r.zoneId() != null ? r.zoneId() : r.siteId();
        });
        when(permitService.grant(any(CreatePermitRequest.class), anyString())).thenAnswer(inv -> {
            CreatePermitRequest r = inv.getArgument(0);
            return permit(r.zoneId());
        });
    }

    private static PlatePermit permit(String zoneId) {
        PlatePermit p = PlatePermit.grant("ABC123", "resident", zoneId, zoneId, T, null, "user-1");
        ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
        return p;
    }

    @Test
    void operatorGrantsPermitInOwnZone() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/permits/")))
                .andExpect(jsonPath("$.plate").value("ABC123"))
                .andExpect(jsonPath("$.permitType").value("resident"))
                .andExpect(jsonPath("$.zoneId").value("z1"))
                .andExpect(jsonPath("$.createdBy").value("user-1"));

        verify(permitService).grant(any(CreatePermitRequest.class), eq("user-1"));
    }

    @Test
    void aPermitWithoutACountryIsSwedishAndTheResponseSaysSo() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.country").value("SE"));

        org.mockito.ArgumentCaptor<CreatePermitRequest> request = org.mockito.ArgumentCaptor.forClass(CreatePermitRequest.class);
        verify(permitService).grant(request.capture(), eq("user-1"));
        org.assertj.core.api.Assertions.assertThat(request.getValue().country()).isEqualTo("SE");
    }

    @Test
    void aPermitIsGrantedToAPlateOfAnotherCountryAndThatPlateMayHaveAForeignFormat() throws Exception {
        // 9 characters is no Swedish plate, a Danish one may be longer than a Swedish
        String body = "{\"plate\":\"ab 123456\",\"country\":\"DK\",\"permitType\":\"resident\",\"zoneId\":\"z1\"}";
        when(permitService.grant(any(CreatePermitRequest.class), anyString())).thenAnswer(inv -> {
            CreatePermitRequest r = inv.getArgument(0);
            PlatePermit p = PlatePermit.grant("AB123456", r.country(), "resident", "z1", "z1", T, null, "user-1");
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.plate").value("AB123456"))
                .andExpect(jsonPath("$.country").value("DK"));

        org.mockito.ArgumentCaptor<CreatePermitRequest> request = org.mockito.ArgumentCaptor.forClass(CreatePermitRequest.class);
        verify(permitService).grant(request.capture(), eq("user-1"));
        org.assertj.core.api.Assertions.assertThat(request.getValue().country()).isEqualTo("DK");
    }

    @Test
    void aCountryThatIsNoCountryCodeIsRejected() throws Exception {
        for (String country : List.of("Norway", "N", "12", "S-")) {
            String body = "{\"plate\":\"ABC123\",\"country\":\"" + country + "\",\"permitType\":\"resident\",\"zoneId\":\"z1\"}";
            mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(body)
                            .with(user("operator", List.of(), List.of("z1"))))
                    .andExpect(status().isBadRequest());
        }
        verify(permitService, never()).grant(any(), anyString());
    }

    @Test
    void theSwedishFormatStillAppliesToASwedishPlateAndAPlateTooLongForTheCountryIsRejected() throws Exception {
        // no country: SE, and a Swedish plate has at most 7 characters
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plate\":\"ABCDEFGHI\",\"permitType\":\"resident\",\"zoneId\":\"z1\"}")
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isBadRequest());
        verify(permitService, never()).grant(any(), anyString());
    }

    @Test
    void operatorCannotGrantForAnotherZoneNorGlobally() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(GLOBAL_BODY)
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());

        verify(permitService, never()).grant(any(), anyString());
    }

    @Test
    void adminMayGrantGlobalPermits() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(GLOBAL_BODY)
                        .with(user("admin", List.of(), List.of())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.zoneId").doesNotExist());
    }

    @Test
    void driversAndAnonymousCannotManagePermits() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/permits").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/permits/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void permitsNeedThePermitReadOrManagePermission() throws Exception {
        when(permitService.get(zonePermit.getId())).thenReturn(zonePermit);
        for (var denied : List.of(userWith("operator", List.of("violation:read", "violation:resolve"), List.of(), List.of("z1")),
                userWith("operator", List.of(), List.of(), List.of("z1")),
                userWithoutClaim("operator", List.of(), List.of("z1")),
                userWithoutClaim("admin", List.of(), List.of()))) {
            mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY).with(denied)).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/permits").with(denied)).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/permits/{id}", zonePermit.getId()).with(denied)).andExpect(status().isForbidden());
            mvc.perform(delete("/api/v1/permits/{id}", zonePermit.getId()).with(denied)).andExpect(status().isForbidden());
        }
        verify(permitService, never()).grant(any(), anyString());
        verify(permitService, never()).revoke(any());
    }

    @Test
    void permitReadIsEnoughToReadAndNotToWrite() throws Exception {
        when(permitService.get(zonePermit.getId())).thenReturn(zonePermit);
        when(permitService.search(isNull(), any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of(zonePermit)));
        var reader = userWith("operator", List.of("permit:read"), List.of(), List.of("z1"));

        mvc.perform(get("/api/v1/permits").with(reader)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/permits/{id}", zonePermit.getId()).with(reader)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY).with(reader)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/permits/{id}", zonePermit.getId()).with(reader)).andExpect(status().isForbidden());
        verify(permitService, never()).grant(any(), anyString());
        verify(permitService, never()).revoke(any());
    }

    @Test
    void permitManageDoesNotImplyReadingPermits() throws Exception {
        when(permitService.get(zonePermit.getId())).thenReturn(zonePermit);
        var writer = userWith("operator", List.of("permit:manage"), List.of(), List.of("z1"));

        mvc.perform(get("/api/v1/permits").with(writer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/permits/{id}", zonePermit.getId()).with(writer)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY).with(writer)).andExpect(status().isCreated());
        mvc.perform(delete("/api/v1/permits/{id}", zonePermit.getId()).with(writer)).andExpect(status().isNoContent());
        verify(permitService, never()).search(isNull(), any(), any(), any(), any(), any());
    }

    @Test
    void operatorWithOnlyPermitManageStillGetsTheZoneScopeAndAdminsTheClaim() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(userWith("operator", List.of("permit:manage"), List.of(), List.of("z1"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(userWith("operator", List.of("permit:manage"), List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON).content(GLOBAL_BODY)
                        .with(token("admin", List.of("permit:manage"), List.of(), List.of())))
                .andExpect(status().isCreated());
    }

    @Test
    void invalidBodyIsABadRequestWithFieldErrors() throws Exception {
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plate\":\"\",\"permitType\":\"\"}")
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.errors").isArray());
        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plate\":\"AB<script>\",\"permitType\":\"x\",\"zoneId\":\"z1\"}")
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isBadRequest());
        verify(permitService, never()).grant(any(), anyString());
    }

    @Test
    void operatorListIsRestrictedToOwnZonesAndGlobalPermits() throws Exception {
        when(permitService.search(isNull(), isNull(), isNull(), isNull(), any(), any())).thenReturn(new PageImpl<>(List.of(zonePermit, globalPermit)));

        mvc.perform(get("/api/v1/permits").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "2"))
                .andExpect(jsonPath("$.length()").value(2));

        verify(permitService).search(isNull(), isNull(), isNull(), isNull(), eq(List.of("z1")), any());
    }

    @Test
    void theListCanBeFilteredOnTheCountryOfThePlate() throws Exception {
        when(permitService.search(eq("NO"), eq("AB12345"), isNull(), isNull(), isNull(), any())).thenReturn(new PageImpl<>(List.of(zonePermit)));

        mvc.perform(get("/api/v1/permits?plate=AB12345&country=NO").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());

        verify(permitService).search(eq("NO"), eq("AB12345"), isNull(), isNull(), isNull(), any());
    }

    @Test
    void adminListIsUnrestricted() throws Exception {
        when(permitService.search(isNull(), eq("ABC123"), isNull(), isNull(), isNull(), any())).thenReturn(new PageImpl<>(List.of(zonePermit)));

        mvc.perform(get("/api/v1/permits?plate=ABC123").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk());

        verify(permitService).search(isNull(), eq("ABC123"), isNull(), isNull(), isNull(), any());
    }

    @Test
    void listingAForeignZoneIsForbidden() throws Exception {
        mvc.perform(get("/api/v1/permits?zoneId=z9").with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void getChecksTheZoneButGlobalPermitsAreReadable() throws Exception {
        when(permitService.get(zonePermit.getId())).thenReturn(zonePermit);
        when(permitService.get(globalPermit.getId())).thenReturn(globalPermit);

        mvc.perform(get("/api/v1/permits/{id}", zonePermit.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/permits/{id}", zonePermit.getId()).with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/permits/{id}", globalPermit.getId()).with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isOk());
    }

    @Test
    void deleteRevokesWithZonePolicyAnd404ForUnknown() throws Exception {
        when(permitService.get(zonePermit.getId())).thenReturn(zonePermit);
        when(permitService.get(globalPermit.getId())).thenReturn(globalPermit);
        UUID unknown = UUID.randomUUID();
        when(permitService.get(unknown)).thenThrow(new ResourceNotFoundException("Permit", unknown));

        mvc.perform(delete("/api/v1/permits/{id}", zonePermit.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isNoContent());
        verify(permitService).revoke(zonePermit.getId());

        mvc.perform(delete("/api/v1/permits/{id}", zonePermit.getId()).with(user("operator", List.of(), List.of("z2"))))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/permits/{id}", globalPermit.getId()).with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/permits/{id}", globalPermit.getId()).with(user("admin", List.of(), List.of())))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/permits/{id}", unknown).with(user("admin", List.of(), List.of())))
                .andExpect(status().isNotFound());
    }

    @Test
    void aDriverSeesThePermitsOfTheirOwnPlatesOnly() throws Exception {
        when(myPermitService.of(any())).thenReturn(List.of(new MyPermitResponse(UUID.randomUUID(), "ABC123", "SE", "resident", "s1", "z1", "Storgatan 1", null, null, T, null)));

        mvc.perform(get("/api/v1/permits/mine").with(user("driver", List.of("ABC123", "NO:AB 12345"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].plate").value("ABC123"))
                .andExpect(jsonPath("$[0].place").value("Storgatan 1"))
                .andExpect(jsonPath("$[0].createdBy").doesNotExist());

        // the plates come from the caller's directory entry, as COUNTRY:PLATE keys, not from the request
        org.mockito.ArgumentCaptor<java.util.Collection<String>> keys = org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(myPermitService).of(keys.capture());
        org.assertj.core.api.Assertions.assertThat(keys.getValue()).containsExactlyInAnyOrder("SE:ABC123", "NO:AB12345");
    }

    @Test
    void staffAndAnonymousCannotUseTheDriverList() throws Exception {
        mvc.perform(get("/api/v1/permits/mine")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/permits/mine").with(user("operator", List.of(), List.of("z1")))).andExpect(status().isForbidden());
        verify(myPermitService, never()).of(any());
    }

    @Test
    void aPermitForASpotIsGrantedWithItsSpotAndTheAnswerNamesIt() throws Exception {
        UUID spot = UUID.randomUUID();
        when(permitService.siteOf(any(CreatePermitRequest.class))).thenReturn("z1");
        PlatePermit reserved = PlatePermit.grant("ABC123", "SE", "resident", "z1", "z1", spot, T, null, "user-1");
        ReflectionTestUtils.setField(reserved, "id", UUID.randomUUID());
        when(permitService.grant(any(CreatePermitRequest.class), anyString())).thenReturn(reserved);

        mvc.perform(post("/api/v1/permits").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plate\":\"abc 123\",\"permitType\":\"resident\",\"spotId\":\"" + spot + "\"}")
                        .with(user("operator", List.of(), List.of("z1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.spotId").value(spot.toString()));

        org.mockito.ArgumentCaptor<CreatePermitRequest> sent = org.mockito.ArgumentCaptor.forClass(CreatePermitRequest.class);
        verify(permitService).grant(sent.capture(), anyString());
        org.assertj.core.api.Assertions.assertThat(sent.getValue().spotId()).isEqualTo(spot);
    }
}
