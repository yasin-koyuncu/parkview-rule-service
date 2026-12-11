package com.parkview.ruleengine.controller;

import com.parkview.platform.domain.Strings;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.request.CreatePermitRequest;
import com.parkview.ruleengine.dto.response.MyPermitResponse;
import com.parkview.ruleengine.dto.response.PermitResponse;
import com.parkview.ruleengine.mapper.PermitMapper;
import com.parkview.ruleengine.security.RuleAccessPolicy;
import com.parkview.ruleengine.util.PlateCountries;
import com.parkview.platform.security.PlateDirectory;
import com.parkview.platform.security.servlet.AuthenticatedUser;
import com.parkview.platform.security.servlet.CurrentUser;
import com.parkview.ruleengine.service.violation.MyPermitService;
import com.parkview.ruleengine.service.violation.PermitService;
import com.parkview.platform.web.PagedResponses;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/permits")
@RequiredArgsConstructor
@Tag(name = "Permits", description = "Permits that allow a plate to park in permit spots. Reading needs permit:read, "
        + "granting and revoking need permit:manage.")
public class PermitController {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));

    private final PermitService permitService;
    private final MyPermitService myPermits;
    private final PlateDirectory plateDirectory;
    private final CurrentUser currentUser;
    private final RuleAccessPolicy accessPolicy;

    @PostMapping
    @PreAuthorize("hasAuthority('permit:manage')")
    @Operation(summary = "Grant a permit",
            description = "Needs permit:manage. Valid in a zone (zoneId; its site is taken), in the whole of a site (siteId without zoneId) "
                    + "or, with neither, at every site. Operators may grant permits for their sites; a permit for every site needs an administrator.")
    @ApiResponse(responseCode = "201", description = "Created; Location points to the new permit")
    @ApiResponse(responseCode = "400", description = "Invalid body")
    @ApiResponse(responseCode = "403", description = "Not allowed for this site")
    @ApiResponse(responseCode = "422", description = "validTo is not after validFrom, or the zone belongs to another site than siteId")
    public ResponseEntity<PermitResponse> create(@Valid @RequestBody CreatePermitRequest request) {
        AuthenticatedUser user = currentUser.require();
        accessPolicy.requireSite(user, permitService.siteOf(request));
        PlatePermit permit = permitService.grant(request, user.userId());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").build(permit.getId());
        return ResponseEntity.created(location).body(PermitMapper.toResponse(permit));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('permit:read')")
    @Operation(summary = "List permits",
            description = "Needs permit:read. Newest first. Operators see the permits of their sites and the permits valid at every site; administrators see all.")
    @ApiResponse(responseCode = "200", description = "A page of permits; the total is in the X-Total-Count header")
    public ResponseEntity<List<PermitResponse>> list(
            @Parameter(description = "Only this plate (with its registration country, default SE)") @RequestParam(required = false) String plate,
            @Parameter(description = "Registration country of the plate, ISO 3166-1 alpha-2. With plate: default SE. Without plate: only the permits "
                    + "of plates of this country (omitted: every country)", example = "SE")
            @RequestParam(required = false) @Pattern(regexp = PlateCountries.PARAMETER_PATTERN, message = "{parkview.constraints.countryCode}")
            String country,
            @Parameter(description = "Only this site") @RequestParam(required = false) String siteId,
            @Parameter(description = "Only this zone") @RequestParam(required = false) String zoneId,
            @Parameter(description = "Zero-based page") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, at most 500") @RequestParam(defaultValue = "100") int size) {
        AuthenticatedUser user = currentUser.require();
        String site = Strings.blankToNull(siteId);
        String zone = Strings.blankToNull(zoneId);
        if (site != null) {
            accessPolicy.requireSite(user, site);
        }
        if (zone != null) {
            accessPolicy.requireZone(user, zone);
        }
        List<String> visibleSites = user.isAdmin() ? null : List.copyOf(user.sites());
        return PagedResponses.of(permitService
                .search(country, plate, site, zone, visibleSites, PagedResponses.pageable(page, size, NEWEST_FIRST))
                .map(PermitMapper::toResponse));
    }

    @GetMapping("/mine")
    @PreAuthorize("hasRole('DRIVER')")
    @Operation(summary = "The permits of my own plates",
            description = "For a driver: the permits (valid now or later, not ended) of the plates the caller has registered, with the place in words "
                    + "(the address of the zone, else of the site; none for a permit valid at every site). Which plates are theirs is decided here, "
                    + "never by the request. Oldest start first.")
    @ApiResponse(responseCode = "200", description = "The permits, possibly none")
    public List<MyPermitResponse> mine() {
        return myPermits.of(plateDirectory.countryPlateKeysOf(currentUser.require().userId()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permit:read')")
    @Operation(summary = "Get a permit", description = "Needs permit:read.")
    @ApiResponse(responseCode = "200", description = "The permit")
    @ApiResponse(responseCode = "403", description = "The permit belongs to a site the operator does not manage")
    @ApiResponse(responseCode = "404", description = "Unknown permit")
    public PermitResponse get(@PathVariable UUID id) {
        PlatePermit permit = permitService.get(id);
        if (permit.getSiteId() != null) {
            accessPolicy.requireSite(currentUser.require(), permit.getSiteId());
        }
        return PermitMapper.toResponse(permit);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('permit:manage')")
    @Operation(summary = "Revoke a permit", description = "Needs permit:manage. Permits valid at every site can only be revoked by an administrator.")
    @ApiResponse(responseCode = "204", description = "Revoked")
    @ApiResponse(responseCode = "403", description = "Not allowed for this site")
    @ApiResponse(responseCode = "404", description = "Unknown permit")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        accessPolicy.requireSite(currentUser.require(), permitService.get(id).getSiteId());
        permitService.revoke(id);
        return ResponseEntity.noContent().build();
    }
}
