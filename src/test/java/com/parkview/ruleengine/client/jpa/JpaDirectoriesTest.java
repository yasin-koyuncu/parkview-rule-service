package com.parkview.ruleengine.client.jpa;

import com.parkview.platform.domain.Place;
import tools.jackson.databind.ObjectMapper;
import com.parkview.ruleengine.domain.value.ParkingSpot;
import com.parkview.ruleengine.geometry.PolygonGeometry;
import com.parkview.ruleengine.domain.value.ZoneInfo;
import com.parkview.ruleengine.domain.value.ZoneRule;
import com.parkview.ruleengine.readmodel.ParkingSpotViewRepository;
import com.parkview.ruleengine.readmodel.PlateOwnerViewRepository;
import com.parkview.ruleengine.readmodel.SessionViewRepository;
import com.parkview.ruleengine.readmodel.SiteViewRepository;
import com.parkview.ruleengine.readmodel.ZoneRuleViewRepository;
import com.parkview.ruleengine.readmodel.ZoneViewRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The tables read here belong to other services; test-schema.sql creates them with the columns the read models do not map too. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class JpaDirectoriesTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withInitScript("test-schema.sql");

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ParkingSpotViewRepository spotViews;
    @Autowired
    PlateOwnerViewRepository plateViews;
    @Autowired
    ZoneViewRepository zoneViews;
    @Autowired
    ZoneRuleViewRepository ruleViews;
    @Autowired
    SessionViewRepository sessionViews;
    @Autowired
    SiteViewRepository siteViews;

    private JpaSpotDirectory spots;
    private JpaPlateOwnerDirectory owners;
    private JpaZoneDirectory zones;
    private JpaZoneRuleDirectory rules;
    private JpaActiveSessionDirectory sessions;

    @BeforeEach
    void adapters() {
        jdbc.update("delete from sessions.sessions");
        jdbc.update("delete from mapping.zone_rules");
        jdbc.update("delete from mapping.parking_spots");
        jdbc.update("delete from identity.user_plates");
        jdbc.update("delete from mapping.zones");
        spots = new JpaSpotDirectory(spotViews, tools.jackson.databind.json.JsonMapper.builder().build());
        owners = new JpaPlateOwnerDirectory(plateViews);
        zones = new JpaZoneDirectory(zoneViews);
        rules = new JpaZoneRuleDirectory(ruleViews, tools.jackson.databind.json.JsonMapper.builder().build());
        sessions = new JpaActiveSessionDirectory(sessionViews);
    }

    private void insertSpot(String zone, String shape, String type, String permit, String coordinates, Integer boundary, Integer permitGrace) {
        jdbc.update("""
                insert into mapping.parking_spots (zone_id, type, shape, coordinates, spot_number, permit_type, boundary_grace_min, permit_grace_min)
                values (?, ?, ?, ?::jsonb, 'A1', ?, ?, ?)""", zone, type, shape, coordinates, permit, boundary, permitGrace);
    }

    @Test
    void polygonSpotsAreParsedFromJsonbInEitherWinding() {
        insertSpot("z1", "polygon", "permit", "resident", "[[0, 0], [0, 10], [10, 10], [10, 0]]", 10, 30);
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [10, 0], [10, 10], [0, 10]]", null, null);

        List<ParkingSpot> found = spots.polygonSpotsOf("z1");

        assertThat(found).hasSize(2);
        assertThat(found).allSatisfy(s -> assertThat(PolygonGeometry.area(s.polygon())).isEqualTo(100.0));
        ParkingSpot permit = found.stream().filter(s -> "permit".equals(s.type())).findFirst().orElseThrow();
        assertThat(permit.permitType()).isEqualTo("resident");
        assertThat(permit.boundaryGraceMin()).isEqualTo(10);
        assertThat(permit.permitGraceMin()).isEqualTo(30);
        assertThat(permit.maxMinutes()).isZero();
        assertThat(permit.spotNumber()).isEqualTo("A1");
        ParkingSpot paid = found.stream().filter(s -> "paid".equals(s.type())).findFirst().orElseThrow();
        assertThat(paid.boundaryGraceMin()).isNull();
        assertThat(paid.permitGraceMin()).isNull();
    }

    @Test
    void pointSpotsOtherZonesAndBrokenPolygonsAreIgnored() {
        insertSpot("z1", "point", "paid", null, "[59.3, 18.0]", null, null);
        insertSpot("z2", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [1, 1]]", null, null);
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);

        assertThat(spots.polygonSpotsOf("z1")).hasSize(1);
        assertThat(spots.polygonSpotsOf("unknown")).isEmpty();
    }

    @Test
    void coordinatesOfTheWrongJsonShapeSkipOnlyThatSpot() {
        insertSpot("z1", "polygon", "paid", null, "\"not-a-polygon\"", null, null);
        insertSpot("z1", "polygon", "paid", null, "{\"x\": 1}", null, null);
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, \"a\"], [10, 10]]", null, null);
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);

        assertThat(spots.polygonSpotsOf("z1")).hasSize(1);
    }

    private UUID insertViewSpot(String zone, UUID viewId, String shape, String imagePolygon, String coordinates) {
        return jdbc.queryForObject("""
                insert into mapping.parking_spots (zone_id, type, shape, coordinates, spot_number, view_id, image_polygon)
                values (?, 'permit', ?, ?::jsonb, 'V1', ?, ?::jsonb) returning id""",
                UUID.class, zone, shape, coordinates, viewId, imagePolygon);
    }

    @Test
    void legacySpotsAreThoseDrawnOnNoViewAndAnUnpositionedGeoSpotIsSkipped() {
        UUID view = UUID.randomUUID();
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);
        insertViewSpot("z1", view, "polygon", "[[5, 5], [5, 50], [50, 50]]", "[[0, 0], [0, 10], [10, 10]]");
        jdbc.update("insert into mapping.parking_spots (zone_id, type, shape, coordinates) values ('z1', 'paid', 'polygon', null)");

        List<ParkingSpot> found = spots.polygonSpotsOf("z1");

        assertThat(found).hasSize(1);
        assertThat(found.get(0).spotNumber()).isEqualTo("A1");
    }

    @Test
    void viewSpotsUseTheImagePolygonOfThatViewOnly() {
        UUID view = UUID.randomUUID();
        UUID otherView = UUID.randomUUID();
        UUID geoSpot = insertViewSpot("z1", view, "geo", "[[0, 0], [0, 20], [20, 20], [20, 0]]", null);
        insertViewSpot("z1", otherView, "polygon", "[[1, 1], [1, 9], [9, 9]]", "[[1, 1], [1, 9], [9, 9]]");
        insertViewSpot("z2", view, "polygon", "[[1, 1], [1, 9], [9, 9]]", null);
        insertViewSpot("z1", view, "polygon", null, "[[1, 1], [1, 9], [9, 9]]");
        insertViewSpot("z1", view, "polygon", "[[1, 1], [2, 2]]", null);
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);

        List<ParkingSpot> found = spots.polygonSpotsOfView("z1", view);

        assertThat(found).hasSize(1);
        ParkingSpot spot = found.get(0);
        assertThat(spot.id()).isEqualTo(geoSpot);
        assertThat(spot.zoneId()).isEqualTo("z1");
        assertThat(spot.spotNumber()).isEqualTo("V1");
        assertThat(spot.type()).isEqualTo("permit");
        assertThat(PolygonGeometry.area(spot.polygon())).isEqualTo(400.0);
        assertThat(spots.polygonSpotsOfView("z1", UUID.randomUUID())).isEmpty();
    }

    @Test
    void theSpotNumberIsReadForLegacyAndViewSpots() {
        UUID view = UUID.randomUUID();
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);
        UUID onView = insertViewSpot("z1", view, "polygon", "[[1, 1], [1, 9], [9, 9]]", null);
        UUID legacy = jdbc.queryForObject("select id from mapping.parking_spots where view_id is null", UUID.class);

        assertThat(spots.spotNumberOf(legacy)).contains("A1");
        assertThat(spots.spotNumberOf(onView)).contains("V1");
        assertThat(spots.spotNumberOf(UUID.randomUUID())).isEmpty();
    }

    @Test
    void aSpotIsFoundWithItsSiteZoneAndNumber() {
        insertSpot("z1", "polygon", "paid", null, "[[0, 0], [0, 10], [10, 10]]", null, null);
        UUID spot = jdbc.queryForObject("select id from mapping.parking_spots", UUID.class);

        assertThat(spots.spotOf(spot)).hasValueSatisfying(ref -> {
            assertThat(ref.zoneId()).isEqualTo("z1");
            assertThat(ref.spotNumber()).isEqualTo("A1");
            assertThat(ref.siteId()).isNotBlank();
        });
        assertThat(spots.spotOf(UUID.randomUUID())).isEmpty();
    }

    @Test
    void plateOwnerAndZoneAddressLookups() {
        UUID user = UUID.randomUUID();
        jdbc.update("insert into identity.user_plates (user_id, plate) values (?, 'ABC123')", user);
        jdbc.update("insert into mapping.zones (id, address) values ('z1', 'Storgatan 1'), ('z2', null), ('z3', '  ')");

        assertThat(owners.ownerOf("SE", "ABC123")).contains(user);
        assertThat(owners.ownerOf("SE", "NOPE11")).isEmpty();
        assertThat(zones.addressOf("z1")).contains("Storgatan 1");
        assertThat(zones.addressOf("z2")).isEmpty();
        assertThat(zones.addressOf("z3")).isEmpty();
        assertThat(zones.addressOf("z9")).isEmpty();
    }

    @Test
    void theCurrencyOfASiteIsReadUpperCaseAndAMissingOrInvalidOneIsEmpty() {
        jdbc.update("delete from mapping.sites where id like 'cur-%'");
        jdbc.update("insert into mapping.sites (id, currency) values ('cur-nok', 'NOK'), ('cur-low', ' eur '), ('cur-bad', 'XXQ'), ('cur-blank', '')");
        JpaSiteDirectory sites = new JpaSiteDirectory(siteViews);

        assertThat(sites.currencyOf("cur-nok")).contains("NOK");
        assertThat(sites.currencyOf("cur-low")).contains("EUR");
        assertThat(sites.currencyOf("cur-bad")).isEmpty();
        assertThat(sites.currencyOf("cur-blank")).isEmpty();
        assertThat(sites.currencyOf("cur-unknown")).isEmpty();
        assertThat(sites.currencyOf(null)).isEmpty();
    }

    @Test
    void theNameOfASiteIsReadAndABlankOrUnknownOneIsEmpty() {
        jdbc.update("delete from mapping.sites where id like 'nm-%'");
        jdbc.update("insert into mapping.sites (id, name) values ('nm-1', 'Huddinge sjukhusområde'), ('nm-blank', '  ')");
        JpaSiteDirectory sites = new JpaSiteDirectory(siteViews);

        assertThat(sites.nameOf("nm-1")).contains("Huddinge sjukhusområde");
        assertThat(sites.nameOf("nm-blank")).isEmpty();
        assertThat(sites.nameOf("nm-unknown")).isEmpty();
        assertThat(sites.nameOf(null)).isEmpty();
    }

    @Test
    void zoneInfoAppliesDefaultsForNullColumns() {
        jdbc.update("insert into mapping.zones (id, address, max_minutes, country, timezone) values ('z1', 'Storgatan 1', 90, 'NO', 'Europe/Oslo')");
        jdbc.update("insert into mapping.zones (id) values ('z2')");

        assertThat(zones.infoOf("z1")).contains(new ZoneInfo("Storgatan 1", 90, "NO", ZoneId.of("Europe/Oslo")));
        assertThat(zones.infoOf("z2")).contains(ZoneInfo.unknown());
        assertThat(zones.infoOf("z9")).isEmpty();
    }

    @Test
    void zoneRulesAreMappedToTheDomainRule() {
        jdbc.update("""
                insert into mapping.zone_rules (zone_id, label, priority, vehicle_types, permit_required, weekdays, start_time, end_time,
                                        applies_holidays, max_minutes, no_parking)
                values ('z1', 'Night', 5, '{Truck, BUS}', 'resident', '{6,7}', '22:00', '06:00', false, 90, true)""");
        jdbc.update("insert into mapping.zone_rules (zone_id, label, enabled) values ('z1', 'Off', false)");

        List<ZoneRule> found = rules.enabledRulesOf("z1");

        assertThat(found).hasSize(1);
        ZoneRule rule = found.get(0);
        assertThat(rule.zoneId()).isEqualTo("z1");
        assertThat(rule.priority()).isEqualTo(5);
        assertThat(rule.vehicleTypes()).containsExactly("truck", "bus");
        assertThat(rule.permitRequired()).isEqualTo("resident");
        assertThat(rule.weekdays()).isEqualTo(Set.of(6, 7));
        assertThat(rule.start()).isEqualTo(LocalTime.of(22, 0));
        assertThat(rule.end()).isEqualTo(LocalTime.of(6, 0));
        assertThat(rule.appliesHolidays()).isFalse();
        assertThat(rule.maxMinutes()).isEqualTo(90);
        assertThat(rule.noParking()).isTrue();
        assertThat(rules.enabledRulesOf("nope")).isEmpty();
    }

    @Test
    void dayTypesStagesAndLimitFromOfARuleAreMapped() {
        jdbc.update("""
                insert into mapping.zone_rules (zone_id, label, day_types, stages, limit_from, daily_cap)
                values ('z1', 'Disc', '{WEEKDAY,HOLIDAY}', '[{"minutes":120,"kind":"DISC"},{"minutes":null,"kind":"OVER"}]'::jsonb, 'WINDOW_START', 90)""");

        ZoneRule rule = rules.enabledRulesOf("z1").get(0);

        assertThat(rule.dayTypes()).containsExactlyInAnyOrder(com.parkview.ruleengine.country.DayType.WEEKDAY, com.parkview.ruleengine.country.DayType.HOLIDAY);
        assertThat(rule.definedMaxMinutes()).isEqualTo(120);
        assertThat(rule.limitFrom()).isEqualTo(com.parkview.ruleengine.domain.type.LimitFrom.WINDOW_START);
        assertThat(rule.dailyCap()).isEqualByComparingTo("90");
    }

    @Test
    void validityDatesAndSeasonOfARuleAreMappedAndARuleWithoutThemIsInForceEveryDay() {
        jdbc.update("""
                insert into mapping.zone_rules (zone_id, label, valid_from, valid_to, season_from, season_to)
                values ('z1', 'Winter', '2026-12-28', '2028-03-31', '11-01', '03-31')""");
        jdbc.update("insert into mapping.zone_rules (zone_id, label) values ('z1', 'Always')");
        // switched off: the switch wins over every date, so the rule is not read although today is inside its dates
        jdbc.update("""
                insert into mapping.zone_rules (zone_id, label, enabled, valid_from, valid_to)
                values ('z1', 'Off', false, '2000-01-01', '2999-12-31')""");

        List<ZoneRule> found = rules.enabledRulesOf("z1");

        assertThat(found).extracting(ZoneRule::label).containsExactlyInAnyOrder("Winter", "Always");
        ZoneRule winter = found.stream().filter(r -> r.label().equals("Winter")).findFirst().orElseThrow();
        assertThat(winter.validFrom()).isEqualTo(java.time.LocalDate.of(2026, 12, 28));
        assertThat(winter.validTo()).isEqualTo(java.time.LocalDate.of(2028, 3, 31));
        assertThat(winter.seasonFrom()).isEqualTo(java.time.MonthDay.of(11, 1));
        assertThat(winter.seasonTo()).isEqualTo(java.time.MonthDay.of(3, 31));
        ZoneRule always = found.stream().filter(r -> r.label().equals("Always")).findFirst().orElseThrow();
        assertThat(always.hasValidity()).isFalse();
        assertThat(always.inForceOn(java.time.LocalDate.of(2030, 7, 1))).isTrue();
    }

    @Test
    void theOwnerOfAPlateIsLookedUpInTheCountryOfThePlate() {
        UUID swede = UUID.randomUUID();
        UUID norwegian = UUID.randomUUID();
        jdbc.update("insert into identity.user_plates (user_id, plate, country) values (?, 'ABC123', 'SE'), (?, 'ABC123', 'NO')", swede, norwegian);

        assertThat(owners.ownerOf("SE", "ABC123")).contains(swede);
        assertThat(owners.ownerOf("NO", "ABC123")).contains(norwegian);
        assertThat(owners.ownerOf("DK", "ABC123")).isEmpty();
    }

    @Test
    void theActiveSessionOfASwedishPlateIsNotTheSessionOfTheSameTextOnANorwegianPlate() {
        UUID swedish = UUID.randomUUID();
        UUID norwegian = UUID.randomUUID();
        jdbc.update("insert into sessions.sessions (id, plate, country, zone_id, started_at) values (?, 'ABC123', 'SE', 'z1', '2026-10-12T09:00:00Z')", swedish);
        jdbc.update("insert into sessions.sessions (id, plate, country, zone_id, started_at) values (?, 'ABC123', 'NO', 'z1', '2026-10-12T10:00:00Z')", norwegian);

        assertThat(sessions.idOfActiveSession("SE", "ABC123", Place.of("z1", "z1"))).contains(swedish);
        assertThat(sessions.idOfActiveSession("NO", "ABC123", Place.of("z1", "z1"))).contains(norwegian);
        assertThat(sessions.startOfActiveSession("NO", "ABC123", Place.of("z1", "z1"))).contains(Instant.parse("2026-10-12T10:00:00Z"));
        assertThat(sessions.idOfActiveSession("DK", "ABC123", Place.of("z1", "z1"))).isEmpty();
    }

    @Test
    void theStartOfTheActiveSessionIsReadPerPlateAndZone() {
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at) values ('ABC123', 'z1', '2026-10-12T09:00:00Z')");
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at, ended_at) values ('DEF456', 'z1', '2026-10-12T09:00:00Z', '2026-10-12T10:00:00Z')");

        assertThat(sessions.startOfActiveSession("SE", "ABC123", Place.of("z1", "z1"))).contains(Instant.parse("2026-10-12T09:00:00Z"));
        assertThat(sessions.startOfActiveSession("SE", "ABC123", Place.of("z2", "z2"))).isEmpty();
        assertThat(sessions.startOfActiveSession("SE", "DEF456", Place.of("z1", "z1"))).isEmpty();
        assertThat(sessions.startOfActiveSession("SE", "NOPE11", Place.of("z1", "z1"))).isEmpty();
    }

    @Test
    void theIdOfTheActiveSessionIsReadPerPlateAndZoneAndVoidedOrEndedOnesHaveNone() {
        UUID active = UUID.randomUUID();
        jdbc.update("insert into sessions.sessions (id, plate, zone_id, started_at) values (?, 'ABC123', 'z1', '2026-10-12T09:00:00Z')", active);
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at, ended_at) values ('DEF456', 'z1', '2026-10-12T09:00:00Z', '2026-10-12T10:00:00Z')");
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at, voided_at) values ('VOID11', 'z1', '2026-10-12T09:00:00Z', '2026-10-12T09:30:00Z')");

        assertThat(sessions.idOfActiveSession("SE", "ABC123", Place.of("z1", "z1"))).contains(active);
        assertThat(sessions.idOfActiveSession("SE", "ABC123", Place.of("z2", "z2"))).isEmpty();
        assertThat(sessions.idOfActiveSession("SE", "DEF456", Place.of("z1", "z1"))).isEmpty();
        assertThat(sessions.idOfActiveSession("SE", "VOID11", Place.of("z1", "z1"))).isEmpty();
        assertThat(sessions.idOfActiveSession("SE", "ABC123", Place.of(null, "z1"))).isEmpty();
    }

    @Test
    void aVoidedSessionIsNotActive() {
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at, voided_at) values ('VOID11', 'z1', '2026-10-12T09:00:00Z', '2026-10-12T09:30:00Z')");
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at, voided_at) values ('BOTH11', 'z1', '2026-10-12T10:00:00Z', '2026-10-12T10:30:00Z')");
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at) values ('BOTH11', 'z1', '2026-10-12T08:00:00Z')");

        assertThat(sessions.startOfActiveSession("SE", "VOID11", Place.of("z1", "z1"))).isEmpty();
        // the newer session is voided, so the older active one counts
        assertThat(sessions.startOfActiveSession("SE", "BOTH11", Place.of("z1", "z1"))).contains(Instant.parse("2026-10-12T08:00:00Z"));
    }
}
