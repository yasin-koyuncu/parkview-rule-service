package com.parkview.ruleengine.service.violation;

import com.parkview.ruleengine.client.SpotDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.dto.response.MyPermitResponse;
import com.parkview.ruleengine.repository.PlatePermitRepository;
import com.parkview.ruleengine.service.cache.RuleCacheService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MyPermitServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-12T08:00:00Z");

    private final PlatePermitRepository repository = mock(PlatePermitRepository.class);
    private final RuleCacheService places = mock(RuleCacheService.class);
    private final SpotDirectory spots = mock(SpotDirectory.class);
    private final MyPermitService service = new MyPermitService(repository, places, spots, Clock.fixed(NOW, ZoneOffset.UTC));

    private static PlatePermit permit(String plate, String country, String type, String siteId, String zoneId, Instant from) {
        PlatePermit p = PlatePermit.grant(plate, country, type, siteId, zoneId, from, null, "operator");
        ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
        return p;
    }

    @Test
    void listsThePermitsOfEachOwnPlateWithThePlaceInWords() {
        when(repository.currentOf("SE", "ABC123", NOW)).thenReturn(List.of(
                permit("ABC123", "SE", "resident", "s1", "z1", Instant.parse("2026-01-01T00:00:00Z")),
                permit("ABC123", "SE", "ev", "s1", null, Instant.parse("2026-03-01T00:00:00Z")),
                permit("ABC123", "SE", "disabled", null, null, Instant.parse("2026-02-01T00:00:00Z"))));
        when(places.zoneOf("z1")).thenReturn(new ZoneInfo("Storgatan 1", 0, "SE", ZoneId.of("Europe/Stockholm")));
        when(places.siteOf("s1")).thenReturn(new ZoneInfo("Torget 3", 0, "SE", ZoneId.of("Europe/Stockholm")));

        List<MyPermitResponse> mine = service.of(Set.of("SE:ABC123"));

        assertThat(mine).extracting(MyPermitResponse::permitType).containsExactly("resident", "disabled", "ev");
        assertThat(mine).extracting(MyPermitResponse::place).containsExactly("Storgatan 1", null, "Torget 3");
    }

    @Test
    void askedPerPlateWithItsCountryAndOnlyForOwnPlates() {
        when(repository.currentOf(anyString(), anyString(), any())).thenReturn(List.of());

        service.of(Set.of("NO:AB12345"));

        verify(repository).currentOf("NO", "AB12345", NOW);
        verify(repository, never()).currentOf(eq("SE"), anyString(), any());
    }

    @Test
    void aMalformedKeyIsIgnored() {
        assertThat(service.of(Set.of("ABC123", ":X", "SE:"))).isEmpty();
        verify(repository, never()).currentOf(anyString(), anyString(), any());
    }

    @Test
    void aPermitOfASpotSaysWhichSpotByItsNumber() {
        UUID spot = UUID.randomUUID();
        PlatePermit reserved = PlatePermit.grant("ABC123", "SE", "resident", "s1", "z1", spot, Instant.parse("2026-01-01T00:00:00Z"), null, "operator");
        ReflectionTestUtils.setField(reserved, "id", UUID.randomUUID());
        when(repository.currentOf("SE", "ABC123", NOW)).thenReturn(List.of(reserved));
        when(places.zoneOf("z1")).thenReturn(new ZoneInfo("Storgatan 1", 0, "SE", ZoneId.of("Europe/Stockholm")));
        when(spots.spotNumberOf(spot)).thenReturn(Optional.of("12"));

        List<MyPermitResponse> mine = service.of(Set.of("SE:ABC123"));

        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).spotId()).isEqualTo(spot);
        assertThat(mine.get(0).spotLabel()).isEqualTo("12");
        assertThat(mine.get(0).place()).isEqualTo("Storgatan 1");
    }

    @Test
    void aPermitWithoutASpotHasNoSpotLabelAndAsksNoSpotDirectory() {
        when(repository.currentOf("SE", "ABC123", NOW)).thenReturn(List.of(permit("ABC123", "SE", "resident", "s1", null, Instant.parse("2026-01-01T00:00:00Z"))));
        when(places.siteOf("s1")).thenReturn(new ZoneInfo("Torget 3", 0, "SE", ZoneId.of("Europe/Stockholm")));

        MyPermitResponse only = service.of(Set.of("SE:ABC123")).get(0);

        assertThat(only.spotId()).isNull();
        assertThat(only.spotLabel()).isNull();
        verify(spots, never()).spotNumberOf(any());
    }
}
