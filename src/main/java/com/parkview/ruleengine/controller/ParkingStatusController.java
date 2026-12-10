package com.parkview.ruleengine.controller;

import com.parkview.platform.security.Plates;
import com.parkview.platform.security.servlet.AuthenticatedUser;
import com.parkview.platform.security.servlet.CurrentUser;
import com.parkview.ruleengine.dto.response.ParkingStatusResponse;
import com.parkview.ruleengine.security.RuleAccessPolicy;
import com.parkview.ruleengine.service.status.ParkingStatusService;
import com.parkview.ruleengine.util.PlateCountries;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/parking-status")
@RequiredArgsConstructor
@Tag(name = "Parking status", description = "What applies to a running parking now, decided by the rule engine (ADR 0026)")
public class ParkingStatusController {

    private final ParkingStatusService statusService;
    private final CurrentUser currentUser;
    private final RuleAccessPolicy accessPolicy;

    @GetMapping("/plate/{plate}")
    @PreAuthorize("hasRole('DRIVER') or hasAuthority('violation:read')")
    @Operation(summary = "What applies to the running parkings of a plate",
            description = "One entry per active parking of the plate, most recently started first: the mode that applies now (paid, free, free up to a limit, "
                    + "permit in order or missing, prohibited), the stay limit, the open violation with the end of its grace period, and the next change "
                    + "(for example the tariff or a prohibition that starts at a time of day). A plate is its text and its registration country "
                    + "(country, default SE). Drivers may only ask for plates they have registered; operators holding violation:read any plate, "
                    + "seeing only the parkings at their sites.")
    @ApiResponse(responseCode = "200", description = "The statuses, possibly none")
    @ApiResponse(responseCode = "403", description = "A driver asked for a plate that is not theirs")
    public List<ParkingStatusResponse> byPlate(
            @PathVariable String plate,
            @Parameter(description = "Registration country of the plate, ISO 3166-1 alpha-2; default SE (ADR 0025 D9). Not the country of a site.",
                    example = "SE")
            @RequestParam(required = false) @Pattern(regexp = PlateCountries.PARAMETER_PATTERN, message = "{parkview.constraints.countryCode}")
            String country) {
        AuthenticatedUser user = currentUser.require();
        String plateCountry = PlateCountries.of(country);
        accessPolicy.requirePlate(user, plateCountry, plate);
        String normalized = Plates.normalizeOrNull(plate);
        if (normalized == null) {
            return List.of();
        }
        List<String> sites = accessPolicy.siteScopeOf(user).orElse(null);
        return statusService.ofPlate(plateCountry, normalized, sites).stream().map(ParkingStatusResponse::of).toList();
    }
}
