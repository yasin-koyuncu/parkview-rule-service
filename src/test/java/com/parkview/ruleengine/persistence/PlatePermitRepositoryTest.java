package com.parkview.ruleengine.persistence;

import com.parkview.platform.domain.Place;
import com.parkview.ruleengine.client.SpotDirectory;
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
import java.util.UUID;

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
    @MockitoBean
    SpotDirectory spotDirectory;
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
        return repository.countHeldTypes("SE", plate, List.of(type.toLowerCase(Locale.ROOT)), zone, zone, PlatePermitRepository.NO_SPOT, at) == 1;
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
        assertThat(repository.countHeldTypes("NO", "ABC123", List.of("resident"), "z1", "z1", PlatePermitRepository.NO_SPOT, NOW)).isZero();
        assertThat(service.holdsAll("NO", "ABC123", Place.of("z1", "z1"), List.of("resident"), NOW)).isFalse();
    }

    @Test
    void aPermitIsGrantedToAPlateOfAnotherCountryAndCoversThatPlateOnly() {
        service.grant(new CreatePermitRequest("AB 12345", "resident", "z1", null, null, null, "NO"), "op");

        assertThat(repository.countHeldTypes("NO", "AB12345", List.of("resident"), "z1", "z1", PlatePermitRepository.NO_SPOT, NOW)).isEqualTo(1);
        assertThat(repository.countHeldTypes("SE", "AB12345", List.of("resident"), "z1", "z1", PlatePermitRepository.NO_SPOT, NOW)).isZero();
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

        assertThat(repository.countHeldTypes("SE", "ABC123", List.of("resident", "disabled"), "z1", "z1", PlatePermitRepository.NO_SPOT, NOW)).isEqualTo(1);
        assertThat(repository.countHeldTypes("SE", "ABC123", List.of("resident", "disabled"), "z2", "z2", PlatePermitRepository.NO_SPOT, NOW)).isEqualTo(2);
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z1", "z1"), List.of("Resident", "disabled"), NOW)).isFalse();
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z2", "z2"), List.of("Resident", "DISABLED"), NOW)).isTrue();
        assertThat(service.holdsAll("SE", "ABC123", Place.of("z2", "z2"), List.of("resident", "RESIDENT"), NOW)).isTrue();
    }

    // ---- reserved parking: a permit tied to one spot ----------------------------------------------------

    private static final UUID SPOT_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID SPOT_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private PlatePermit grantForSpot(String plate, String type, UUID spot) {
        return repository.saveAndFlush(PlatePermit.grant(plate, "SE", type, "z1", "z1", spot, NOW.minusSeconds(60), null, "operator-1"));
    }

    private boolean holdsAt(String plate, UUID spot) {
        return repository.countHeldTypes("SE", plate, List.of("resident"), "z1", "z1", spot == null ? PlatePermitRepository.NO_SPOT : spot, NOW) == 1;
    }

    @Test
    void aPermitOfASpotCoversThatSpotAndNoOther() {
        grantForSpot("ABC123", "resident", SPOT_A);

        assertThat(holdsAt("ABC123", SPOT_A)).isTrue();
        assertThat(holdsAt("ABC123", SPOT_B)).isFalse();
        // and not the zone as a whole, where the spot is not known (a parking status)
        assertThat(holdsAt("ABC123", null)).isFalse();
    }

    @Test
    void aPermitWithoutASpotStillCoversEverySpotOfTheZone() {
        grant("ABC123", "resident", "z1", NOW.minusSeconds(60), null);

        assertThat(holdsAt("ABC123", SPOT_A)).isTrue();
        assertThat(holdsAt("ABC123", SPOT_B)).isTrue();
        assertThat(holdsAt("ABC123", null)).isTrue();
    }

    @Test
    void severalPlatesMayShareASpotAndOnePlateMayHoldSeveralSpots() {
        grantForSpot("ABC123", "resident", SPOT_A);
        grantForSpot("XYZ789", "resident", SPOT_A);
        grantForSpot("ABC123", "resident", SPOT_B);

        assertThat(holdsAt("ABC123", SPOT_A)).isTrue();
        assertThat(holdsAt("XYZ789", SPOT_A)).isTrue();
        assertThat(holdsAt("ABC123", SPOT_B)).isTrue();
        assertThat(holdsAt("XYZ789", SPOT_B)).isFalse();
    }

    @Test
    void aSpotWithAPermitIsReservedForItsPlatesOnly() {
        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_A, NOW)).isFalse();   // no permit of the spot: not reserved
        grant("XYZ789", "resident", "z1", NOW.minusSeconds(60), null);
        grantForSpot("ABC123", "resident", SPOT_A);

        assertThat(service.reservedForOthers("SE", "ABC123", SPOT_A, NOW)).isFalse();
        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_A, NOW)).isTrue();    // a permit for the zone does not open it
        assertThat(service.reservedForOthers("NO", "ABC123", SPOT_A, NOW)).isTrue();    // the same text of another country is another car
        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_B, NOW)).isFalse();

        grantForSpot("XYZ789", "resident", SPOT_A);
        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_A, NOW)).isFalse();   // several plates may share a spot
    }

    @Test
    void aSpotIsReservedOnlyWhileItsPermitIsValid() {
        repository.saveAndFlush(PlatePermit.grant("ABC123", "SE", "resident", "z1", "z1", SPOT_A, NOW, NOW.plusSeconds(3600), "operator-1"));

        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_A, NOW.minusSeconds(1))).isFalse();
        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_A, NOW)).isTrue();
        assertThat(service.reservedForOthers("SE", "XYZ789", SPOT_A, NOW.plusSeconds(3600))).isFalse();
    }

    @Test
    void aSpotPermitAtASpotWithoutAZoneIsAskedAboutBySite() {
        repository.saveAndFlush(PlatePermit.grant("ABC123", "SE", "resident", "s1", null, SPOT_A, NOW.minusSeconds(60), null, "operator-1"));

        assertThat(repository.countHeldTypesAtSite("SE", "ABC123", List.of("resident"), "s1", SPOT_A, NOW)).isEqualTo(1);
        assertThat(repository.countHeldTypesAtSite("SE", "ABC123", List.of("resident"), "s1", SPOT_B, NOW)).isZero();
    }

    @Test
    void theSpotIsStoredAndTheDatabaseRefusesASpotWithoutASite() {
        PlatePermit saved = grantForSpot("ABC123", "resident", SPOT_A);

        assertThat(repository.findById(saved.getId()).orElseThrow().getSpotId()).isEqualTo(SPOT_A);
        assertThatThrownBy(() -> jdbc.update("insert into plate_permits (plate, permit_type, spot_id, created_by) values ('ABC123', 'resident', ?, 'x')", SPOT_A))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void currentPermitsOfAPlateIncludeTheSpotOnes() {
        grantForSpot("ABC123", "resident", SPOT_A);

        assertThat(repository.currentOf("SE", "ABC123", NOW)).extracting(PlatePermit::getSpotId).containsExactly(SPOT_A);
    }

    // ---- the notice before a permit ends (ADR 0035) ----

    private void registered(String plate) {
        jdbc.update("insert into identity.user_plates (user_id, plate, country) values (?, ?, 'SE')", UUID.randomUUID(), plate);
    }

    private static final Instant WEEK = NOW.plusSeconds(7 * 24 * 3600);
    private static final Instant DAY = NOW.plusSeconds(24 * 3600);

    private List<String> dueSoon() {
        return repository.findDueForSoonNotice(NOW, WEEK, PageRequest.of(0, 50)).stream().map(PlatePermit::getPlate).toList();
    }

    @Test
    void theFirstNoticeIsDueForStartedPermitsThatEndWithinTheWindowOfPlatesADriverHasRegistered() {
        registered("SOON01");
        registered("SOON02");
        registered("LATER1");
        registered("ENDED1");
        registered("FUTURE");
        grant("SOON02", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(5 * 24 * 3600));
        grant("SOON01", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(2 * 24 * 3600));
        grant("LATER1", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(9 * 24 * 3600));          // ends after the window
        grant("ENDED1", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.minusSeconds(60));                    // already ended
        grant("FUTURE", "resident", "z1", NOW.plusSeconds(3600), NOW.plusSeconds(3 * 24 * 3600));                              // not started
        grant("NOBODY", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(2 * 24 * 3600));          // plate nobody registered
        grant("SOON01", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), null);                                     // no end: never due

        assertThat(dueSoon()).containsExactly("SOON01", "SOON02");                                                           // soonest end first
    }

    @Test
    void theSecondNoticeHasItsOwnWindowAndItsOwnClaim() {
        registered("DAY001");
        registered("WEEK01");
        grant("DAY001", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(3 * 3600));
        grant("WEEK01", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(3 * 24 * 3600));

        assertThat(repository.findDueForUrgentNotice(NOW, DAY, PageRequest.of(0, 50))).extracting(PlatePermit::getPlate).containsExactly("DAY001");
    }

    @Test
    void aNoticeIsClaimedOnceAndAClaimedPermitIsNotDueAgain() {
        registered("ABC123");
        PlatePermit permit = grant("ABC123", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(2 * 24 * 3600));

        assertThat(repository.claimSoonNotice(permit.getId(), NOW)).isEqualTo(1);
        assertThat(repository.claimSoonNotice(permit.getId(), NOW)).isZero();                       // a second instance gets nothing
        assertThat(dueSoon()).isEmpty();
        assertThat(jdbc.queryForObject("select expiry_soon_sent_at from plate_permits where id = ?", java.sql.Timestamp.class, permit.getId())).isNotNull();
        assertThat(jdbc.queryForObject("select expiry_urgent_sent_at from plate_permits where id = ?", java.sql.Timestamp.class, permit.getId())).isNull();
    }

    @Test
    void theSecondClaimClosesTheFirstToo() {
        registered("ABC123");
        PlatePermit permit = grant("ABC123", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(3 * 3600));

        assertThat(repository.claimUrgentNotice(permit.getId(), NOW)).isEqualTo(1);
        assertThat(repository.claimUrgentNotice(permit.getId(), NOW)).isZero();
        assertThat(dueSoon()).isEmpty();
        assertThat(repository.findDueForUrgentNotice(NOW, DAY, PageRequest.of(0, 50))).isEmpty();
    }

    @Test
    void aPermitThatHasEndedCannotBeClaimed() {
        registered("ABC123");
        PlatePermit permit = grant("ABC123", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), NOW.plusSeconds(60));

        assertThat(repository.claimSoonNotice(permit.getId(), NOW.plusSeconds(120))).isZero();
        assertThat(repository.claimUrgentNotice(permit.getId(), NOW.plusSeconds(120))).isZero();
    }

    @Test
    void anotherPermitOfTheSamePlateTypeAndPlaceThatOutlastsThisOneTakesOverFromIt() {
        Instant end = NOW.plusSeconds(2 * 24 * 3600);
        PlatePermit ending = grant("ABC123", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), end);

        assertThat(repository.countTakingOver(ending.getId())).isZero();                                                       // nothing else yet

        grant("ABC123", "RESIDENT", "z1", end.minusSeconds(3600), end.plus(java.time.Duration.ofDays(365)));                    // the renewal, granted ahead of time
        assertThat(repository.countTakingOver(ending.getId())).isEqualTo(1);                                                    // the type compares without case
    }

    @Test
    void aPermitForTheWholeSiteOrWithoutAnEndAlsoTakesOverButNotAPermitThatDoesNot() {
        Instant end = NOW.plusSeconds(2 * 24 * 3600);
        PlatePermit ending = grant("ABC123", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), end);

        grant("ABC123", "disabled", "z1", NOW.minus(java.time.Duration.ofDays(30)), null);                                      // another type
        grant("ABC123", "resident", "z2", NOW.minus(java.time.Duration.ofDays(30)), null);                                      // another zone
        grant("XYZ789", "resident", "z1", NOW.minus(java.time.Duration.ofDays(30)), null);                                      // another plate
        grant("ABC123", "resident", "z1", NOW.minus(java.time.Duration.ofDays(60)), end.minusSeconds(60));                      // ends before this one
        grant("ABC123", "resident", "z1", end.plusSeconds(3600), end.plus(java.time.Duration.ofDays(365)));                     // starts only after this one ended
        assertThat(repository.countTakingOver(ending.getId())).isZero();

        grant("ABC123", "resident", null, NOW.minus(java.time.Duration.ofDays(30)), null);                                      // every site, no end
        assertThat(repository.countTakingOver(ending.getId())).isEqualTo(1);
    }
}
