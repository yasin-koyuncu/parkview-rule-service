package com.parkview.ruleengine.service.violation;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.SpotDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.domain.value.SpotRef;
import com.parkview.ruleengine.dto.request.CreatePermitRequest;
import com.parkview.ruleengine.repository.PlatePermitRepository;
import com.parkview.platform.web.BusinessRuleException;
import com.parkview.platform.web.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PermitServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");

    private final PlatePermitRepository repository = mock(PlatePermitRepository.class);
    private final ZoneDirectory zones = mock(ZoneDirectory.class);
    private final SpotDirectory spots = mock(SpotDirectory.class);
    private PermitService service;

    @BeforeEach
    void setUp() {
        service = new PermitService(repository, zones, spots, Clock.fixed(NOW, ZoneOffset.UTC));
        org.mockito.Mockito.when(zones.siteOf(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> java.util.Optional.of(inv.getArgument(0)));
        when(repository.save(any(PlatePermit.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void grantNormalisesThePlateAndDefaultsValidFromToNow() {
        PlatePermit permit = service.grant(new CreatePermitRequest("abc-123 ", " resident ", " zone-1 ", null, null), "user-1");

        assertThat(permit.getPlate()).isEqualTo("ABC123");
        assertThat(permit.getPermitType()).isEqualTo("resident");
        assertThat(permit.getZoneId()).isEqualTo("zone-1");
        assertThat(permit.getValidFrom()).isEqualTo(NOW);
        assertThat(permit.getValidTo()).isNull();
        assertThat(permit.getCreatedBy()).isEqualTo("user-1");
        assertThat(permit.isGlobal()).isFalse();
    }

    @Test
    void aPermitWithoutACountryIsForASwedishPlate() {
        PlatePermit permit = service.grant(new CreatePermitRequest("ABC123", "resident", null, null, null), "user-1");

        assertThat(permit.getCountry()).isEqualTo("SE");
    }

    @Test
    void aPermitIsGrantedToThePlateOfItsCountry() {
        PlatePermit permit = service.grant(new CreatePermitRequest("ab 12345", "resident", null, null, null, null, "no"), "user-1");

        assertThat(permit.getCountry()).isEqualTo("NO");
        assertThat(permit.getPlate()).isEqualTo("AB12345");
    }

    @Test
    void blankZoneMeansAGlobalPermit() {
        PlatePermit permit = service.grant(new CreatePermitRequest("ABC123", "resident", "  ", null, null), "user-1");

        assertThat(permit.getZoneId()).isNull();
        assertThat(permit.isGlobal()).isTrue();
    }

    @Test
    void validToMustBeAfterValidFrom() {
        assertThatThrownBy(() -> service.grant(
                new CreatePermitRequest("ABC123", "resident", null, NOW, NOW), "user-1"))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.grant(
                new CreatePermitRequest("ABC123", "resident", null, null, NOW.minusSeconds(1)), "user-1"))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void aPlateWithoutAlphanumericCharactersIsRejected() {
        assertThatThrownBy(() -> service.grant(new CreatePermitRequest(" - ", "resident", null, null, null), "user-1"))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void revokeDeletesAndUnknownIdIsNotFound() {
        PlatePermit permit = PlatePermit.grant("ABC123", "resident", null, null, NOW, null, "u");
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(permit));

        service.revoke(id);

        verify(repository).delete(permit);

        UUID unknown = UUID.randomUUID();
        when(repository.findById(unknown)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.revoke(unknown)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void holdsAllDelegatesToTheRepositoryWithLowerCaseDistinctTypes() {
        when(repository.countHeldTypes("SE", "ABC123", Set.of("resident", "loading"), "zone-1", "zone-1", PlatePermitRepository.NO_SPOT, NOW)).thenReturn(2L);
        when(repository.countHeldTypes("SE", "ABC123", Set.of("resident", "loading"), "zone-2", "zone-2", PlatePermitRepository.NO_SPOT, NOW)).thenReturn(1L);

        assertThat(service.holdsAll("SE", "ABC123", Place.of("zone-1", "zone-1"), List.of("Resident", "LOADING", "resident"), NOW)).isTrue();
        assertThat(service.holdsAll("SE", "ABC123", Place.of("zone-2", "zone-2"), List.of("Resident", "LOADING", "resident"), NOW)).isFalse();
    }

    @Test
    void holdsAllAsksForThePermitsOfThePlateOfThatCountryOnly() {
        when(repository.countHeldTypes("SE", "ABC123", Set.of("resident"), "zone-1", "zone-1", PlatePermitRepository.NO_SPOT, NOW)).thenReturn(1L);
        when(repository.countHeldTypes("NO", "ABC123", Set.of("resident"), "zone-1", "zone-1", PlatePermitRepository.NO_SPOT, NOW)).thenReturn(0L);
        when(repository.countHeldTypesAtSite("NO", "ABC123", Set.of("resident"), "site-1", PlatePermitRepository.NO_SPOT, NOW)).thenReturn(1L);

        Place zone = Place.of("zone-1", "zone-1");
        assertThat(service.holdsAll("SE", "ABC123", zone, List.of("resident"), NOW)).isTrue();
        assertThat(service.holdsAll("NO", "ABC123", zone, List.of("resident"), NOW)).isFalse();
        assertThat(service.holdsAll("NO", "ABC123", Place.of("site-1", null), List.of("resident"), NOW)).isTrue();
    }

    /** The values the search compares {@code country} with: runs the captured specification against a recording criteria builder. */
    @SuppressWarnings("unchecked")
    private List<Object> countryValuesOf(String country, String plate) {
        service.search(country, plate, null, null, null, org.springframework.data.domain.Pageable.unpaged());
        org.mockito.ArgumentCaptor<org.springframework.data.jpa.domain.Specification<PlatePermit>> spec =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.jpa.domain.Specification.class);
        verify(repository).findAll(spec.capture(), any(org.springframework.data.domain.Pageable.class));
        jakarta.persistence.criteria.Root<PlatePermit> root = mock(jakarta.persistence.criteria.Root.class);
        jakarta.persistence.criteria.CriteriaBuilder cb = mock(jakarta.persistence.criteria.CriteriaBuilder.class);
        jakarta.persistence.criteria.Path<Object> countryPath = mock(jakarta.persistence.criteria.Path.class);
        when(root.get("country")).thenReturn(countryPath);
        spec.getValue().toPredicate(root, mock(jakarta.persistence.criteria.CriteriaQuery.class), cb);
        org.mockito.ArgumentCaptor<Object> values = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(cb, org.mockito.Mockito.atLeast(0)).equal(org.mockito.ArgumentMatchers.eq(countryPath), values.capture());
        return values.getAllValues();
    }

    @Test
    void searchByPlateFiltersOnItsCountryAndDefaultsToSE() {
        assertThat(countryValuesOf(null, "abc-123")).containsExactly("SE");
    }

    @Test
    void searchByPlateAndCountryFiltersOnThatCountry() {
        assertThat(countryValuesOf("no", "abc-123")).containsExactly("NO");
    }

    @Test
    void searchWithoutAPlateAndWithoutACountryIsNotRestrictedToACountry() {
        assertThat(countryValuesOf(null, null)).isEmpty();
    }

    @Test
    void searchWithoutAPlateButWithACountryListsThePermitsOfThatCountry() {
        assertThat(countryValuesOf("NO", null)).containsExactly("NO");
    }

    @Test
    void holdsAllOfNothingIsTrueWithoutAQuery() {
        assertThat(service.holdsAll("SE", "ABC123", Place.of("zone-1", "zone-1"), List.of(), NOW)).isTrue();
        verifyNoInteractions(repository);
    }

    // ---- reserved parking: a permit tied to one spot ----------------------------------------------------

    private static final UUID SPOT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    @Test
    void aPermitForASpotTakesTheSiteAndTheZoneOfTheSpot() {
        when(spots.spotOf(SPOT)).thenReturn(Optional.of(new SpotRef("site-1", "zone-1", "12")));

        PlatePermit permit = service.grant(new CreatePermitRequest("ABC123", "resident", null, null, null, null, null, SPOT), "user-1");

        assertThat(permit.getSpotId()).isEqualTo(SPOT);
        assertThat(permit.getSiteId()).isEqualTo("site-1");
        assertThat(permit.getZoneId()).isEqualTo("zone-1");
        assertThat(service.siteOf(new CreatePermitRequest("ABC123", "resident", null, null, null, null, null, SPOT))).isEqualTo("site-1");
    }

    @Test
    void aSpotOutsideTheZonesHasASiteAndNoZone() {
        when(spots.spotOf(SPOT)).thenReturn(Optional.of(new SpotRef("site-1", null, "7")));

        PlatePermit permit = service.grant(new CreatePermitRequest("ABC123", "resident", null, null, null, "site-1", null, SPOT), "user-1");

        assertThat(permit.getSiteId()).isEqualTo("site-1");
        assertThat(permit.getZoneId()).isNull();
        assertThat(permit.isGlobal()).isFalse();
    }

    @Test
    void aSiteOrZoneThatIsNotTheSpotsIsRefused() {
        when(spots.spotOf(SPOT)).thenReturn(Optional.of(new SpotRef("site-1", "zone-1", "12")));

        assertThatThrownBy(() -> service.grant(new CreatePermitRequest("ABC123", "resident", null, null, null, "site-2", null, SPOT), "u"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("spot is not in");
        assertThatThrownBy(() -> service.grant(new CreatePermitRequest("ABC123", "resident", "zone-2", null, null, null, null, SPOT), "u"))
                .isInstanceOf(BusinessRuleException.class);
        verify(repository, never()).save(any(PlatePermit.class));
    }

    @Test
    void anUnknownSpotIsNotFound() {
        when(spots.spotOf(SPOT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.siteOf(new CreatePermitRequest("ABC123", "resident", null, null, null, null, null, SPOT)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void holdsAllAsksWithTheSpotAndWithNoSpotWhenItIsNotKnown() {
        when(repository.countHeldTypes("SE", "ABC123", Set.of("resident"), "zone-1", "zone-1", SPOT, NOW)).thenReturn(1L);
        when(repository.countHeldTypes("SE", "ABC123", Set.of("resident"), "zone-1", "zone-1", PlatePermitRepository.NO_SPOT, NOW)).thenReturn(0L);
        Place zone = Place.of("zone-1", "zone-1");

        assertThat(service.holdsAll("SE", "ABC123", zone, SPOT, List.of("resident"), NOW)).isTrue();
        // a parking status is per session, not per spot: a permit tied to a spot does not count there
        assertThat(service.holdsAll("SE", "ABC123", zone, List.of("resident"), NOW)).isFalse();
    }
}
