package com.parkview.ruleengine.persistence;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.ZoneDirectory;
import com.parkview.ruleengine.domain.PlatePermit;
import com.parkview.ruleengine.dto.request.CreatePermitRequest;
import com.parkview.ruleengine.repository.PlatePermitRepository;
import com.parkview.ruleengine.service.violation.PermitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({PermitService.class, PlatePermitRepositoryTest.FixedClock.class})
class PlatePermitRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withInitScript("test-schema.sql");

    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");

    @org.springframework.boot.test.context.TestConfiguration
    static class FixedClock {
        @org.springframework.context.annotation.Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    /** PermitService asks it for the site of a zone; the tests use zone ids that are their own site. */
    @MockitoBean
    ZoneDirectory zoneDirectory;
    @Autowired
    PlatePermitRepository repository;
    @Autowired
    PermitService service;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        when(zoneDirectory.siteOf(anyString())).thenAnswer(inv -> Optional.of(inv.getArgument(0)));
        jdbc.update("delete from plate_permits");
    }

    private PlatePermit grant(String plate, String type, String zone, Instant from, Instant to) {
        return repository.saveAndFlush(PlatePermit.grant(plate, type, zone, zone, from, to, "operator-1"));
    }

    private boolean holds(String plate, String type, String zone, Instant at) {
        return repository.countHeldTypes("SE", plate, List.of(type.toLowerCase(Locale.ROOT)), zone, zone, at) == 1;
    }

    @Test
    void zoneSpecificPermitCoversOnlyItsZone() {
        grant("ABC123", "resident", "z1", NOW.minusSeconds(60), null);

        assertThat(holds("ABC123", "resident", "z1", NOW)).isTrue();
        assertThat(holds("ABC123", "resident", "z2", NOW)).isFalse();
    }

    @Test
    void globalPermitCoversEveryZone() {
        grant("ABC123", "resident", null, NOW.minusSeconds(60), null);

        assertThat(holds("ABC123", "resident", "z1", NOW)).isTrue();
        assertThat(holds("ABC123", "resident", "anywhere", NOW)).isTrue();
    }

    @Test
    void permitTypeMatchesCaseInsensitivelyAndMustBeTheRequiredOne() {
        grant("ABC123", "Resident", "z1", NOW.minusSeconds(60), null);

        assertThat(holds("ABC123", "RESIDENT", "z1", NOW)).isTrue();
        assertThat(holds("ABC123", "visitor", "z1", NOW)).isFalse();
    }

    @Test
    void otherPlatesDoNotMatch() {
        grant("ABC123", "resident", "z1", NOW.minusSeconds(60), null);

        assertThat(holds("XYZ789", "resident", "z1", NOW)).isFalse();
    }

    @Test
    void validityWindowIsRespected() {
        grant("FUT111", "resident", "z1", NOW.plusSeconds(60), null);
        grant("EXP111", "resident", "z1", NOW.minusSeconds(3600), NOW.minusSeconds(1));
        grant("END111", "resident", "z1", NOW.minusSeconds(3600), NOW);
        grant("OK1111", "resident", "z1", NOW.minusSeconds(3600), NOW.plusSeconds(1));

        assertThat(holds("FUT111", "resident", "z1", NOW)).isFalse();
        assertThat(holds("EXP111", "resident", "z1", NOW)).isFalse();
        assertThat(holds("END111", "resident", "z1", NOW)).isFalse();
        assertThat(holds("OK1111", "resident", "z1", NOW)).isTrue();
        assertThat(holds("FUT111", "resident", "z1", NOW.plusSeconds(60))).isTrue();
    }

    @Test
    void databaseRejectsAnInvertedValidityRange() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into plate_permits (plate, permit_type, valid_from, valid_to, created_by)
                values ('ABC123', 'resident', now(), now() - interval '1 day', 'x')"""))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void serviceSearchFiltersByPlateZoneAndVisibleSites() {
        service.grant(new CreatePermitRequest("ABC 123", "resident", "z1", null, null), "op");
        service.grant(new CreatePermitRequest("ABC123", "visitor", "z2", null, null), "op");
        service.grant(new CreatePermitRequest("ABC123", "resident", null, null, null), "op");
        service.grant(new CreatePermitRequest("XYZ789", "resident", "z1", null, null), "op");
        PageRequest page = PageRequest.of(0, 50);

        assertThat(service.search(null, null, null, null, null, page).getTotalElements()).isEqualTo(4);
        assertThat(service.search(null, "abc-123", null, null, null, page).getTotalElements()).isEqualTo(3);
        assertThat(service.search(null, null, null, "z1", null, page).getTotalElements()).isEqualTo(2);
        assertThat(service.search(null, null, null, null, List.of("z1"), page).getContent())
                .extracting(PlatePermit::getZoneId).containsExactlyInAnyOrder("z1", "z1", null);
        assertThat(service.search(null, null, null, null, List.of(), page).getContent())
                .extracting(PlatePermit::getZoneId).containsOnlyNulls();
    }

    @Test
    void aPermitOfASwedishPlateDoesNotCoverTheSameTextOnAPlateOfAnotherCountry() {
        grant("ABC123", "resident", "z1", NOW.minusSeconds(60), null);

        assertThat(holds("ABC123", "resident", "z1", NOW)).isTrue();
        assertThat(repository.countHeldTypes("NO", "ABC123", List.of("resident"), "z1", "z1", NOW)).isZero();
        assertThat(service.holdsAll("NO", "ABC123", Place.of("z1", "z1"), List.of("resident"), NOW)).isFalse();
    }

    @Test
    void aPermitIsGrantedToAPlateOfAnotherCountryAndCoversThatPlateOnly() {
        service.grant(new CreatePermitRequest("AB 12345", "resident", "z1", null, null, null, "NO"), "op");

        assertThat(repository.countHeldTypes("NO", "AB12345", List.of("resident"), "z1", "z1", NOW)).isEqualTo(1);
        assertThat(repository.countHeldTypes("SE", "AB12345", List.of("resident"), "z1", "z1", NOW)).isZero();
        repository.flush();
        assertThat(jdbc.queryForObject("select country from plate_permits where plate = 'AB12345'", String.class)).isEqualTo("NO");
    }

    @Test
    void theSameTextInTwoCountriesCanHoldTheSamePermitSeparately() {
        service.grant(new CreatePermitRequest("ABC123", "resident", "z1", null, null), "op");
        service.grant(new CreatePermitRequest("ABC123", "resident", "z1", null, null, null, "NO"), "op");
        PageRequest page = PageRequest.of(0, 50);

        assertThat(service.search(null, "ABC123", null, null, null, page).getContent()).extracting(PlatePermit::getCountry).containsExactly("SE");
        assertThat(service.search("NO", "ABC123", null, null, null, page).getContent()).extracting(PlatePermit::getCountry).containsExactly("NO");
        assertThat(service.search("NO", null, null, null, null, page).getTotalElements()).isEqualTo(1);
        assertThat(service.search(null, null, null, null, null, page).getTotalElements()).isEqualTo(2);
    }

    @Test
    void databaseRejectsACountryThatIsNotTwoUpperCaseLetters() {
        // the only statement that may fail in this test: a refused statement aborts the transaction of a @DataJpaTest
        assertThatThrownBy(() -> jdbc.update("""
                insert into plate_permits (plate, country, permit_type, valid_from, created_by)
                values ('ABC123', 'Norway', 'resident', now(), 'x')"""))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("plate_permits_country_check");
    }

    @Test
    void aPermitRowWrittenWithoutACountryIsSwedish() {
        jdbc.update("""
                insert into plate_permits (plate, permit_type, valid_from, created_by)
                values ('DEF456', 'resident', now(), 'x')""");

        assertThat(jdbc.queryForObject("select country from plate_permits where plate = 'DEF456'", String.class)).isEqualTo("SE");
    }

    @Test
    void permitServiceDecidesAtTheGivenInstant() {
        service.grant(new CreatePermitRequest("ABC123", "resident", "z1", NOW.plusSeconds(3600), null), "op");

        assertThat(service.holdsAll("SE", "ABC123", Place.of("z1", "z1"), List.of("resident"), NOW)).isFalse();
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z1", "z1"), List.of("resident"), NOW.plusSeconds(3600))).isTrue();
    }

    @Test
    void severalRequiredTypesAreCheckedInOneQueryAndAllMustBeHeld() {
        grant("ABC123", "Resident", "z1", NOW.minusSeconds(60), null);
        grant("ABC123", "resident", null, NOW.minusSeconds(60), null);
        grant("ABC123", "disabled", "z2", NOW.minusSeconds(60), null);

        assertThat(repository.countHeldTypes("SE", "ABC123", List.of("resident", "disabled"), "z1", "z1", NOW)).isEqualTo(1);
        assertThat(repository.countHeldTypes("SE", "ABC123", List.of("resident", "disabled"), "z2", "z2", NOW)).isEqualTo(2);
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z1", "z1"), List.of("Resident", "disabled"), NOW)).isFalse();
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z2", "z2"), List.of("Resident", "DISABLED"), NOW)).isTrue();
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z2", "z2"), List.of("resident", "RESIDENT"), NOW)).isTrue();
    }
}
