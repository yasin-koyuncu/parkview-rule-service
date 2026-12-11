package com.parkview.ruleengine.service.fine;

import com.parkview.ruleengine.client.SiteDirectory;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.FineEvidence;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.repository.FineEvidenceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The address on a receipt: frozen evidence first, else the zone's and the site's as they are now; never a failure. */
class FineAddressTest {

    private final FineEvidenceRepository evidence = mock(FineEvidenceRepository.class);
    private final ZoneDirectory zones = mock(ZoneDirectory.class);
    private final SiteDirectory sites = mock(SiteDirectory.class);
    private final FineAddress address = new FineAddress(evidence, zones, sites);

    private static Fine fine(String zoneId) {
        Instant t = Instant.parse("2026-10-09T10:00:00Z");
        Violation v = Violation.open(UUID.randomUUID(), "s1", zoneId, "ABC123", null, ViolationType.NO_PARKING, t, t);
        Fine fine = Fine.issue(v, new BigDecimal("700"), "SEK", null, t);
        ReflectionTestUtils.setField(fine, "id", UUID.randomUUID());
        return fine;
    }

    @Test
    void theLiveZoneAddressWinsOverTheSiteAddress() {
        Fine fine = fine("z1");
        when(evidence.findById(fine.getId())).thenReturn(Optional.empty());
        when(zones.addressOf("z1")).thenReturn(Optional.of("Zongatan 1"));
        when(sites.addressOf("s1")).thenReturn(Optional.of("Sitevägen 2"));

        assertThat(address.of(fine).address()).isEqualTo("Zongatan 1");
    }

    @Test
    void aFineWithoutAZoneUsesTheSiteAddress() {
        Fine fine = fine(null);
        when(evidence.findById(fine.getId())).thenReturn(Optional.empty());
        when(sites.addressOf("s1")).thenReturn(Optional.of("Sitevägen 2"));

        assertThat(address.of(fine).address()).isEqualTo("Sitevägen 2");
    }

    @Test
    void theAddressesFrozenWithTheEvidenceWin() {
        Fine fine = fine("z1");
        FineEvidence frozen = mock(FineEvidence.class);
        when(frozen.getZoneAddress()).thenReturn("  ");
        when(frozen.getSiteAddress()).thenReturn("Gamla vägen 3");
        when(evidence.findById(fine.getId())).thenReturn(Optional.of(frozen));
        when(zones.addressOf("z1")).thenReturn(Optional.of("Zongatan 1"));

        assertThat(address.of(fine).address()).isEqualTo("Gamla vägen 3");
    }

    @Test
    void anUnknownPlaceGivesNullInsteadOfFailing() {
        Fine fine = fine("z1");
        when(evidence.findById(fine.getId())).thenReturn(Optional.empty());
        when(zones.addressOf("z1")).thenReturn(Optional.empty());
        when(sites.addressOf("s1")).thenReturn(Optional.empty());

        assertThat(address.of(fine)).isEqualTo(new FineAddress.Place(null, null));
    }

    @Test
    void theSiteNameIsTheNameOfTheSiteAsItIsNowEvenWhenTheAddressIsFrozen() {
        Fine fine = fine("z1");
        FineEvidence frozen = mock(FineEvidence.class);
        when(frozen.getZoneAddress()).thenReturn("Zongatan 1");
        when(evidence.findById(fine.getId())).thenReturn(Optional.of(frozen));
        when(sites.nameOf("s1")).thenReturn(Optional.of("Huddinge sjukhusområde"));

        assertThat(address.of(fine)).isEqualTo(new FineAddress.Place("Zongatan 1", "Huddinge sjukhusområde"));
    }
}
