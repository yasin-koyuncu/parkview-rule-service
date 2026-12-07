package com.parkview.ruleengine.controller;

import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.dto.response.ViolationResponse;
import com.parkview.ruleengine.mapper.ViolationMapper;
import com.parkview.ruleengine.security.RuleAccessPolicy;
import com.parkview.ruleengine.util.PlateCountries;
import com.parkview.platform.security.servlet.AuthenticatedUser;
import com.parkview.platform.security.servlet.CurrentUser;
import com.parkview.ruleengine.service.violation.ViolationQueryService;
import com.parkview.ruleengine.service.violation.ViolationResolver;
import com.parkview.platform.web.PagedResponses;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/violations")
@RequiredArgsConstructor
@Tag(name = "Violations", description = "Parking violations detected by the rule engine")
public class ViolationController {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "detectedAt").and(Sort.by("id"));
    /** The permission that makes the camera snapshot key of a violation visible; drivers never have it (ADR 0008). */
    private static final String EVIDENCE_PERMISSION = "violation:read";

    private final ViolationQueryService violationQuery;
    private final ViolationResolver violationResolver;
    private final CurrentUser currentUser;
    private final RuleAccessPolicy accessPolicy;

    @GetMapping("/site/{siteId}")
    @PreAuthorize("hasAuthority('violation:read')")
    @Operation(summary = "Active violations of a site",
            description = "Violations that are neither resolved nor fined, in the zones of the site and outside them, newest first. Needs "
                    + "permission violation:read and, for operators, one of their sites.")
    @ApiResponse(responseCode = "200", description = "A page of violations; the total is in the X-Total-Count header")
    @ApiResponse(responseCode = "403", description = "Not an operator of this site")
    public ResponseEntity<List<ViolationResponse>> getBySite(
            @PathVariable String siteId,
            @Parameter(description = "Zero-based page") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, at most 500") @RequestParam(defaultValue = "100") int size) {
        accessPolicy.requireSite(currentUser.require(), siteId);
        return PagedResponses.of(violationQuery
                .activeBySite(siteId, PagedResponses.pageable(page, size, NEWEST_FIRST))
                .map(v -> ViolationMapper.toResponse(v, true)));
    }

    @GetMapping("/zone/{zoneId}")
    @PreAuthorize("hasAuthority('violation:read')")
    @Operation(summary = "Active violations of a zone",
            description = "Violations that are neither resolved nor fined, newest first. Needs permission violation:read and, for operators, "
                    + "the site of the zone one of their sites.")
    @ApiResponse(responseCode = "200", description = "A page of violations; the total is in the X-Total-Count header")
    @ApiResponse(responseCode = "403", description = "Not an operator of the site of this zone")
    public ResponseEntity<List<ViolationResponse>> getByZone(
            @PathVariable String zoneId,
            @Parameter(description = "Zero-based page") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, at most 500") @RequestParam(defaultValue = "100") int size) {
        accessPolicy.requireZone(currentUser.require(), zoneId);
        return PagedResponses.of(violationQuery
                .activeByZone(zoneId, PagedResponses.pageable(page, size, NEWEST_FIRST))
                .map(v -> ViolationMapper.toResponse(v, true)));
    }

    @GetMapping("/plate/{plate}")
    @PreAuthorize("hasRole('DRIVER') or hasAuthority('violation:read')")
    @Operation(summary = "All violations of a plate",
            description = "Newest first. A plate is its text and its registration country (country, default SE): the same text in another "
                    + "country is another plate. Drivers may only query plates they have registered (in that country); operators and administrators "
                    + "holding violation:read any plate, an operator seeing only the violations at their sites. Only callers with violation:read get imagePath.")
    @ApiResponse(responseCode = "200", description = "A page of violations; the total is in the X-Total-Count header")
    @ApiResponse(responseCode = "403", description = "A driver asked for a plate that is not theirs")
    public ResponseEntity<List<ViolationResponse>> getByPlate(
            @PathVariable String plate,
            @Parameter(description = "Registration country of the plate, ISO 3166-1 alpha-2; default SE (ADR 0025 D9). Not the country of a site.",
                    example = "SE")
            @RequestParam(required = false) @Pattern(regexp = PlateCountries.PARAMETER_PATTERN, message = "{parkview.constraints.countryCode}")
            String country,
            @Parameter(description = "Zero-based page") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, at most 500") @RequestParam(defaultValue = "100") int size) {
        AuthenticatedUser user = currentUser.require();
        String plateCountry = PlateCountries.of(country);
        accessPolicy.requirePlate(user, plateCountry, plate);
        String normalized = Plates.normalizeOrNull(plate);
        var pageable = PagedResponses.pageable(page, size, NEWEST_FIRST);
        boolean withImagePath = currentUser.hasAuthority(EVIDENCE_PERMISSION);
        List<String> sites = accessPolicy.siteScopeOf(user).orElse(null);
        return PagedResponses.of((sites != null
                ? violationQuery.byPlateInSites(plateCountry, normalized, sites, pageable)
                : violationQuery.byPlate(plateCountry, normalized, pageable))
                .map(v -> ViolationMapper.toResponse(v, withImagePath)));
    }

    @PatchMapping("/{id}/resolve")
    @PreAuthorize("hasAuthority('violation:resolve')")
    @Operation(summary = "Resolve a violation manually",
            description = "Idempotent for an already resolved violation. Publishes violation.resolved with reason MANUAL.")
    @ApiResponse(responseCode = "204", description = "Resolved")
    @ApiResponse(responseCode = "403", description = "Not an operator of the violation's site")
    @ApiResponse(responseCode = "404", description = "Unknown violation")
    @ApiResponse(responseCode = "409", description = "A fine has already been issued")
    public ResponseEntity<Void> resolve(@PathVariable UUID id) {
        accessPolicy.requireSite(currentUser.require(), violationQuery.get(id).getSiteId());
        violationResolver.resolveManually(id);
        return ResponseEntity.noContent().build();
    }
}
