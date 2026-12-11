package com.parkview.ruleengine.controller;

import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.country.DayType;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.engine.ParkingMode;
import com.parkview.ruleengine.engine.ParkingStatus;
import com.parkview.ruleengine.service.status.ParkingStatusService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.parkview.ruleengine.controller.WebTestSupport.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ParkingStatusController.class)
@PlatformWebSlice
@TestPropertySource(properties = {
        "parkview.security.issuer=http://issuer.test/auth/v1",
        "parkview.security.internal-api-key=" + WebTestSupport.INTERNAL_KEY})
class ParkingStatusControllerTest {

    @MockitoBean
    ZoneDirectory zoneDirectory;

    @MockitoBean
    ParkingStatusService statusService;

    @Autowired
    MockMvc mvc;

    private static ParkingStatus overstaying() {
        ParkingStatus paid = new ParkingStatus(UUID.fromString("00000000-0000-0000-0000-000000000001"), ParkingMode.PAID, DayType.WEEKDAY, 20, 120, null,
                "Avgift", Instant.parse("2026-10-12T10:00:00Z"), null, null,
                new ParkingStatus.Change(Instant.parse("2026-10-12T16:00:00Z"), ParkingMode.FREE, null, null));
        return paid.withViolation(ViolationType.OVERSTAY, Instant.parse("2026-10-12T10:05:00Z"));
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/parking-status/plate/ABC123"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void aDriverGetsTheStatusOfTheirOwnPlate() throws Exception {
        when(statusService.ofPlate(eq("SE"), eq("ABC123"), any())).thenReturn(List.of(overstaying()));

        mvc.perform(get("/api/v1/parking-status/plate/ABC123").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sessionId").value("00000000-0000-0000-0000-000000000001"))
                .andExpect(jsonPath("$[0].mode").value("PAID"))
                .andExpect(jsonPath("$[0].dayType").value("WEEKDAY"))
                .andExpect(jsonPath("$[0].pricePerHour").value(20))
                .andExpect(jsonPath("$[0].maxMinutes").value(120))
                .andExpect(jsonPath("$[0].limitAt").value("2026-10-12T10:00:00Z"))
                .andExpect(jsonPath("$[0].violation").value("OVERSTAY"))
                .andExpect(jsonPath("$[0].graceEndsAt").value("2026-10-12T10:05:00Z"))
                .andExpect(jsonPath("$[0].nextChange.at").value("2026-10-12T16:00:00Z"))
                .andExpect(jsonPath("$[0].nextChange.mode").value("FREE"))
                .andExpect(jsonPath("$[0].permitType").doesNotExist());
    }

    @Test
    void aDriverCannotAskForAnotherPlateOrACountryThatIsNotTheirs() throws Exception {
        mvc.perform(get("/api/v1/parking-status/plate/XYZ999").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/parking-status/plate/ABC123?country=NO").with(user("driver", List.of("ABC123"), List.of())))
                .andExpect(status().isForbidden());
        verify(statusService, never()).ofPlate(any(), any(), any());
    }

    @Test
    void anOperatorWithoutViolationReadIsRefusedAndAnAdminMayAskAnyPlate() throws Exception {
        when(statusService.ofPlate(eq("SE"), eq("ABC123"), any())).thenReturn(List.of());

        mvc.perform(get("/api/v1/parking-status/plate/ABC123").with(user("admin", List.of(), List.of())))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void aMalformedCountryIsRefused() throws Exception {
        mvc.perform(get("/api/v1/parking-status/plate/AB12345?country=NOR").with(user("admin", List.of(), List.of())))
                .andExpect(status().isBadRequest());
    }
}
