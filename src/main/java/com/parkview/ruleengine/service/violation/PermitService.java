package com.parkview.ruleengine.service.violation;

import com.parkview.platform.domain.Place;
import com.parkview.platform.domain.Strings;
import com.parkview.platform.security.Plates;
import com.parkview.ruleengine.util.PlateCountries;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.request.CreatePermitRequest;
import com.parkview.ruleengine.engine.PermitDirectory;
import com.parkview.ruleengine.repository.PlatePermitRepository;
import com.parkview.platform.web.BusinessRuleException;
import com.parkview.platform.web.ResourceNotFoundException;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Permit data: the question the rule engine asks ("may this plate park here?") and operator CRUD. A permit is valid at every
 * site (no site, no zone), in the whole of a site (no zone) or in one zone of a site (ADR 0009).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PermitService implements PermitDirectory {

    private final PlatePermitRepository repository;
    private final ZoneDirectory zones;
    private final Clock clock;

    /**
     * True when the plate of the country holds a valid permit of every given type (case-insensitive) that covers the spot at {@code at}: a
     * permit for every site, for the site, or (a spot in a zone) for the zone. One query however many types are required.
     *
     * @param place the place of the spot; without a zone for a spot outside the zones of the site (a permit for a zone does not cover it)
     */
    @Override
    @Transactional(readOnly = true)
    public boolean holdsAll(String country, String normalizedPlate, Place place, Collection<String> permitTypes, Instant at) {
        Set<String> required = permitTypes.stream().map(t -> t.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        if (required.isEmpty()) {
            return true;
        }
        long held = place.hasZone()
                ? repository.countHeldTypes(country, normalizedPlate, required, place.siteId(), place.zoneId(), at)
                : repository.countHeldTypesAtSite(country, normalizedPlate, required, place.siteId(), at);
        return held == required.size();
    }

    /**
     * The site a new permit is for: the site of its zone when it names one (a zone of another site than {@code siteId} is
     * refused), else {@code siteId}; null for a permit valid at every site.
     *
     * @throws ResourceNotFoundException when the zone is not known
     * @throws BusinessRuleException     {@code zone.otherSite} when the zone does not belong to the given site
     */
    @Transactional(readOnly = true)
    public String siteOf(CreatePermitRequest request) {
        Place requested = Place.of(request.siteId(), request.zoneId());
        if (!requested.hasZone()) {
            return requested.siteId();
        }
        String zoneId = requested.zoneId();
        String siteOfZone = zones.siteOf(zoneId).orElseThrow(() -> new ResourceNotFoundException("Zone", zoneId));
        if (requested.hasSite() && !requested.siteId().equals(siteOfZone)) {
            throw BusinessRuleException.coded("zone.otherSite", "The zone belongs to another site");
        }
        return siteOfZone;
    }

    @Transactional
    public PlatePermit grant(CreatePermitRequest request, String createdBy) {
        String plate = Plates.normalizeOrNull(request.plate());
        if (plate == null) {
            throw BusinessRuleException.coded("permit.plateEmpty", "Plate must not be empty");
        }
        String country = PlateCountries.of(request.country());
        Instant validFrom = request.validFrom() != null ? request.validFrom() : clock.instant();
        if (request.validTo() != null && !request.validTo().isAfter(validFrom)) {
            throw BusinessRuleException.coded("permit.validToNotAfterValidFrom", "validTo must be after validFrom");
        }
        String zoneId = Strings.blankToNull(request.zoneId());
        String siteId = siteOf(request);
        PlatePermit permit = repository.save(PlatePermit.grant(
                plate, country, request.permitType(), siteId, zoneId, validFrom, request.validTo(), createdBy));
        log.info("Permit {} granted ({} for plate {}:{}, site {}, zone {})", permit.getId(), permit.getPermitType(),
                country, Plates.mask(plate), siteId == null ? "all" : siteId, zoneId == null ? "all" : zoneId);
        return permit;
    }

    /**
     * @param country      optional filter: the registration country of the plate. With a {@code plate} it defaults to {@code SE} (a plate is
     *                     its country and its text, ADR 0025 D9); without one, no country means every country
     * @param plate        optional filter (normalised here)
     * @param siteId       optional filter
     * @param zoneId       optional filter
     * @param visibleSites sites the caller may see besides permits valid at every site; null means no restriction (administrators)
     */
    @Transactional(readOnly = true)
    public Page<PlatePermit> search(String country, String plate, String siteId, String zoneId, Collection<String> visibleSites,
                                    Pageable pageable) {
        Place scope = Place.of(siteId, zoneId);
        Specification<PlatePermit> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            String normalized = Plates.normalizeOrNull(plate);
            if (normalized != null) {
                predicates.add(cb.equal(root.get("plate"), normalized));
                predicates.add(cb.equal(root.get("country"), PlateCountries.of(country)));
            } else if (country != null && !country.isBlank()) {
                predicates.add(cb.equal(root.get("country"), PlateCountries.of(country)));
            }
            if (scope.hasSite()) {
                predicates.add(cb.equal(root.get("siteId"), scope.siteId()));
            }
            if (scope.hasZone()) {
                predicates.add(cb.equal(root.get("zoneId"), scope.zoneId()));
            }
            if (visibleSites != null) {
                Predicate global = cb.isNull(root.get("siteId"));
                predicates.add(visibleSites.isEmpty() ? global : cb.or(global, root.get("siteId").in(visibleSites)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return repository.findAll(spec, pageable);
    }

    @Transactional(readOnly = true)
    public PlatePermit get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Permit", id));
    }

    @Transactional
    public void revoke(UUID id) {
        PlatePermit permit = get(id);
        repository.delete(permit);
        log.info("Permit {} revoked", id);
    }
}
