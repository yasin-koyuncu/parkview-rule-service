package com.parkview.ruleengine;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.parkview.ruleengine.domain.type.PaidMethod;
import com.parkview.ruleengine.domain.type.DisputeChannel;
import com.parkview.ruleengine.domain.type.DisputeStatus;
import com.parkview.platform.messaging.InvalidEventException;
import com.parkview.ruleengine.messaging.KafkaFeed;
import com.parkview.ruleengine.messaging.RuleEvents;
import com.parkview.ruleengine.messaging.RuleKafkaListeners;
import com.parkview.ruleengine.service.fine.DisputeService;
import com.parkview.ruleengine.service.fine.FineManagementService;
import com.parkview.platform.web.ConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The service as deployed, against real Postgres and without a broker: events in through the Kafka listeners ({@link KafkaFeed} hands them the records the
 * broker would deliver), rows and events out (the real outbox relay delivers to a {@link RecordingOutboxSink} instead of Kafka).
 * Mirrors the cases of the platform end-to-end suite without needing the whole compose stack.
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.datasource.password=unused-overridden-by-service-connection",
        "parkview.security.issuer=http://localhost:1/auth/v1",
        "spring.kafka.listener.auto-startup=false",   // no broker: the listeners are called directly (KafkaFeed)
        "parkview.rule-engine.expire-sweep-ms=300",
        "parkview.rule-engine.stale-sweep-ms=300",
        "parkview.rule-engine.stale-minutes=15"})
class RuleServiceFlowTest {

    /** The sink of the relay: what the outbox would send to Kafka is recorded here (it replaces the Kafka sink of the platform, so no producer exists). */
    @TestConfiguration
    static class RecordingSinkConfiguration {
        @Bean
        RecordingOutboxSink recordingOutboxSink() {
            return new RecordingOutboxSink();
        }
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withInitScript("test-schema.sql");

    private static final String SPOT_POLYGON = "[[0, 0], [0, 10], [10, 10], [10, 0]]";
    private static final List<List<Integer>> VEHICLE_IN_SPOT = List.of(List.of(0, 0), List.of(0, 10), List.of(10, 10), List.of(10, 0));
    private static final List<List<Integer>> VEHICLE_ELSEWHERE = List.of(List.of(100, 100), List.of(100, 110), List.of(110, 110), List.of(110, 100));
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    RuleKafkaListeners listeners;
    @Autowired
    RecordingOutboxSink sink;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    FineManagementService fineService;
    @Autowired
    DisputeService disputeService;

    /** Every published event that {@link #awaitEvent} has read ("event type body"), so tests can also assert what was NOT repeated. */
    private final List<String> consumed = new ArrayList<>();
    private KafkaFeed feed;
    private int read;

    @BeforeEach
    void setUp() {
        consumed.clear();
        feed = new KafkaFeed(listeners, mapper);
        sink.clear();
        read = 0;
    }

    private String newZone(String spotType, String permitType) {
        String zone = "zone-" + UUID.randomUUID();
        jdbc.update("insert into mapping.zones (id, address) values (?, 'Testgatan 1')", zone);
        jdbc.update("""
                insert into mapping.parking_spots (zone_id, type, shape, coordinates, spot_number, permit_type)
                values (?, ?, 'polygon', ?::jsonb, 'A1', ?)""", zone, spotType, SPOT_POLYGON, permitType);
        return zone;
    }

    private static String newPlate() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
    }

    private void detect(String zone, String plate, List<List<Integer>> polygon) {
        feed.send("parkview.vehicle", "vehicle.detected", Map.of(
                "cameraId", "cam-1", "zoneId", zone, "plate", plate, "vehiclePolygon", polygon,
                "iou", 1.0, "confidence", 0.9, "timestamp", System.currentTimeMillis()));
    }

    private void detect(String zone, String plate, String vehicleClass) {
        feed.send("parkview.vehicle", "vehicle.detected", Map.of(
                "cameraId", "cam-1", "zoneId", zone, "plate", plate, "vehiclePolygon", VEHICLE_IN_SPOT,
                "iou", 1.0, "confidence", 0.9, "timestamp", System.currentTimeMillis(), "vehicleClass", vehicleClass));
    }

    private void detectOfCountry(String zone, String plate, String country) {
        feed.send("parkview.vehicle", "vehicle.detected", Map.of(
                "cameraId", "cam-1", "zoneId", zone, "plate", plate, "country", country, "vehiclePolygon", VEHICLE_IN_SPOT,
                "iou", 1.0, "confidence", 0.9, "timestamp", System.currentTimeMillis()));
    }

    /** Waits until a violation was created for a marker plate: everything sent before it has been processed. */
    private void awaitProcessed() {
        String marker = newPlate();
        detect(newZone("no_parking", null), marker, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", marker);
    }

    private Map<String, Object> violationRow(String plate) {
        return jdbc.queryForMap("select * from spot_violations where plate = ?", plate);
    }

    private JsonNode awaitEvent(String eventType, String plate) {
        JsonNode[] found = new JsonNode[1];
        await().atMost(20, TimeUnit.SECONDS).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            List<RecordingOutboxSink.Published> all = sink.published();
            while (found[0] == null && read < all.size()) {
                RecordingOutboxSink.Published message = all.get(read++);
                JsonNode body = mapper.readTree(message.body());
                consumed.add(message.eventType() + " " + body);
                if (eventType.equals(message.eventType()) && plate.equals(body.path("plate").asText())) {
                    assertThat(message.messageId()).isNotNull();
                    assertThat(message.topic()).isEqualTo(RuleEvents.VIOLATION_TOPIC);
                    found[0] = body;
                }
            }
            assertThat(found[0]).as("event " + eventType + " for " + plate).isNotNull();
        });
        return found[0];
    }

    private void detectOnView(String zone, String plate, List<List<Integer>> polygon, UUID viewId) {
        feed.send("parkview.vehicle", "vehicle.detected", Map.of(
                "cameraId", "cam-1", "zoneId", zone, "plate", plate, "vehiclePolygon", polygon,
                "iou", 1.0, "confidence", 0.9, "timestamp", System.currentTimeMillis(), "viewId", viewId.toString()));
    }

    @Test
    void anObservationOnACameraViewIsMatchedAgainstTheSpotsOfThatViewAndALegacyOneAgainstTheLegacySpots() {
        String zone = "zone-" + UUID.randomUUID();
        UUID view = UUID.randomUUID();
        jdbc.update("insert into mapping.zones (id, address) values (?, 'Testgatan 1')", zone);
        // a legacy spot at the origin (raw camera pixels) and a spot drawn on a view far away (image polygon, no coordinates)
        jdbc.update("""
                insert into mapping.parking_spots (zone_id, type, shape, coordinates, spot_number)
                values (?, 'no_parking', 'polygon', ?::jsonb, 'LEGACY')""", zone, SPOT_POLYGON);
        jdbc.update("""
                insert into mapping.parking_spots (zone_id, type, shape, coordinates, spot_number, view_id, image_polygon)
                values (?, 'no_parking', 'polygon', null, 'ON-VIEW', ?, ?::jsonb)""", zone, view, "[[100, 100], [100, 110], [110, 110], [110, 100]]");
        String legacyAtView = newPlate();
        String viewAtLegacy = newPlate();
        String onView = newPlate();
        String legacy = newPlate();

        detect(zone, legacyAtView, VEHICLE_ELSEWHERE);                       // legacy event, where only the view spot is
        detectOnView(zone, viewAtLegacy, VEHICLE_IN_SPOT, view);             // view event, where only the legacy spot is
        detectOnView(zone, onView, VEHICLE_ELSEWHERE, view);
        detect(zone, legacy, VEHICLE_IN_SPOT);

        String sql = "select s.spot_number from spot_violations v join mapping.parking_spots s on s.id = v.spot_id where v.plate = ?";
        await().atMost(20, TimeUnit.SECONDS).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            assertThat(jdbc.queryForList(sql, String.class, onView)).containsExactly("ON-VIEW");
            assertThat(jdbc.queryForList(sql, String.class, legacy)).containsExactly("LEGACY");
        });
        awaitProcessed();
        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate in (?, ?)", Integer.class, legacyAtView, viewAtLegacy)).isZero();
    }

    @Test
    void wrongPermitViolationIsCreatedOnceAndPublished() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        UUID owner = UUID.randomUUID();
        jdbc.update("insert into identity.user_plates (user_id, plate) values (?, ?)", owner, plate);

        detect(zone, plate, VEHICLE_IN_SPOT);
        detect(zone, plate, VEHICLE_IN_SPOT);
        detect(zone, plate, VEHICLE_IN_SPOT);

        JsonNode created = awaitEvent("violation.created", plate);
        assertThat(created.get("violationType").asText()).isEqualTo("WRONG_PERMIT");
        assertThat(created.get("zoneId").asText()).isEqualTo(zone);
        assertThat(created.get("zoneAddress").asText()).isEqualTo("Testgatan 1");
        assertThat(created.get("userId").asText()).isEqualTo(owner.toString());
        assertThat(created.get("spotNumber").asText()).isEqualTo("A1");
        assertThat(created.get("graceMinutes").asInt()).isEqualTo(30);
        assertThat(created.get("cameraId").asText()).isEqualTo("cam-1");
        assertThat(created.get("timestamp").asLong()).isPositive();
        // an observation without a country is a Swedish plate (ADR 0025 D9), and the event says so
        assertThat(created.get("country").asText()).isEqualTo("SE");

        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, plate)).isEqualTo(1);
        assertThat(violationRow(plate).get("violation_type")).isEqualTo("WRONG_PERMIT");
        assertThat(violationRow(plate).get("country")).isEqualTo("SE");
    }

    @Test
    void aNorwegianPlateGetsItsOwnViolationAndOwnerAndASwedishPermitOfTheSameTextDoesNotCoverIt() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        UUID norwegianOwner = UUID.randomUUID();
        UUID swedishOwner = UUID.randomUUID();
        jdbc.update("insert into identity.user_plates (user_id, plate, country) values (?, ?, 'NO'), (?, ?, 'SE')",
                norwegianOwner, plate, swedishOwner, plate);
        jdbc.update("insert into plate_permits (plate, country, permit_type, zone_id, created_by, valid_from) values (?, 'SE', 'resident', ?, 'op', now() - interval '1 hour')",
                plate, zone);

        detectOfCountry(zone, plate, "NO");

        JsonNode created = awaitEvent("violation.created", plate);
        assertThat(created.get("country").asText()).isEqualTo("NO");
        assertThat(created.get("userId").asText()).isEqualTo(norwegianOwner.toString());
        assertThat(violationRow(plate).get("country")).isEqualTo("NO");
    }

    @Test
    void aValidPermitMeansNoViolationAndAnOpenOneIsResolvedAsCorrected() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);

        jdbc.update("insert into plate_permits (plate, permit_type, zone_id, created_by, valid_from) values (?, 'Resident', ?, 'op', now() - interval '1 hour')", plate, zone);
        detect(zone, plate, VEHICLE_IN_SPOT);

        JsonNode resolved = awaitEvent("violation.resolved", plate);
        assertThat(resolved.get("reason").asText()).isEqualTo("CORRECTED");
        assertThat(resolved.get("occurredAt").asText()).isNotBlank();
        assertThat(violationRow(plate).get("resolution_reason")).isEqualTo("CORRECTED");
        assertThat(violationRow(plate).get("resolved_at")).isNotNull();
    }

    @Test
    void aPlateWithAPermitNeverGetsAViolation() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        jdbc.update("insert into plate_permits (plate, permit_type, zone_id, created_by, valid_from) values (?, 'resident', null, 'op', now() - interval '1 hour')", plate);

        detect(zone, plate, VEHICLE_IN_SPOT);
        String marker = newPlate();
        detect(newZone("no_parking", null), marker, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", marker);

        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, plate)).isZero();
    }

    @Test
    void movingAwayResolvesTheViolationAsLeftOnceNobodyConfirmedItForAWhile() {
        String zone = newZone("no_parking", null);
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        assertThat(awaitEvent("violation.created", plate).get("violationType").asText()).isEqualTo("NO_PARKING");
        // last confirmed longer ago than miss-resolve-after-seconds (90), younger than the stale window (15 minutes)
        jdbc.update("update spot_violations set last_seen_at = now() - interval '5 minutes' where plate = ?", plate);

        detect(zone, plate, VEHICLE_ELSEWHERE);

        assertThat(awaitEvent("violation.resolved", plate).get("reason").asText()).isEqualTo("LEFT");
    }

    @Test
    void aSingleMissRightAfterAConfirmationLeavesTheViolationOpenAndTheNextSightingIsTheSameViolation() {
        String zone = newZone("no_parking", null);
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);
        Object openedAt = violationRow(plate).get("opened_at");
        Object graceUntil = violationRow(plate).get("grace_until");

        detect(zone, plate, VEHICLE_ELSEWHERE);   // one observation that fits no spot (review F12)
        awaitProcessed();                          // the observations of the topic are handled in order

        assertThat(violationRow(plate).get("resolved_at")).as("one miss resolves nothing").isNull();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitProcessed();

        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, plate)).isEqualTo(1);
        assertThat(violationRow(plate).get("grace_until")).as("the grace period is not started again").isEqualTo(graceUntil);
        assertThat(violationRow(plate).get("opened_at")).isEqualTo(openedAt);
    }

    @Test
    void expiredViolationBecomesAFineThatIsPaidByThePaymentEvent() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        UUID owner = UUID.randomUUID();
        jdbc.update("insert into identity.user_plates (user_id, plate) values (?, ?)", owner, plate);
        UUID sessionId = UUID.randomUUID();
        jdbc.update("insert into sessions.sessions (id, plate, zone_id, started_at) values (?, ?, ?, now() - interval '10 minutes')", sessionId, plate, zone);

        detect(zone, plate, VEHICLE_IN_SPOT);
        assertThat(awaitEvent("violation.created", plate).get("sessionId").asText()).isEqualTo(sessionId.toString());
        jdbc.update("update spot_violations set grace_until = now() - interval '1 minute' where plate = ?", plate);

        JsonNode fineEvent = awaitEvent("fine.issued", plate);
        UUID fineId = UUID.fromString(fineEvent.get("fineId").asText());
        assertThat(fineEvent.get("sessionId").asText()).isEqualTo(sessionId.toString());
        assertThat(fineEvent.get("amount").decimalValue()).isEqualByComparingTo("700");
        assertThat(fineEvent.get("currency").asText()).isEqualTo("SEK");
        assertThat(jdbc.queryForObject("select currency from fines where id = ?", String.class, fineId)).isEqualTo("SEK");
        assertThat(fineEvent.get("userId").asText()).isEqualTo(owner.toString());
        assertThat(fineEvent.get("zoneAddress").asText()).isEqualTo("Testgatan 1");
        assertThat(fineEvent.get("violationId").asText()).isEqualTo(violationRow(plate).get("id").toString());

        Map<String, Object> fine = jdbc.queryForMap("select * from fines where id = ?", fineId);
        assertThat(fine.get("reason")).isEqualTo("wrong_permit");
        assertThat(fine.get("session_id")).isEqualTo(sessionId);
        assertThat(fine.get("paid")).isEqualTo(false);
        assertThat(violationRow(plate).get("fine_id")).isEqualTo(fineId);
        assertThat(violationRow(plate).get("fine_issued_at")).isNotNull();

        feed.send("parkview.payment", "payment.completed.fine", Map.of(
                "paymentId", UUID.randomUUID().toString(), "referenceId", fineId.toString(), "referenceType", "FINE",
                "amount", 700, "currency", "SEK", "timestamp", System.currentTimeMillis()));

        await().atMost(15, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select paid from fines where id = ?", Boolean.class, fineId)).isTrue());

        // the stream is told once, with the online method; the payment is recorded in the audit trail without an actor
        JsonNode paidEvent = awaitEvent("fine.paid", plate);
        assertThat(paidEvent.get("fineId").asText()).isEqualTo(fineId.toString());
        assertThat(paidEvent.get("zoneId").asText()).isEqualTo(zone);
        assertThat(paidEvent.get("amount").decimalValue()).isEqualByComparingTo("700");
        assertThat(paidEvent.get("currency").asText()).isEqualTo("SEK");
        assertThat(paidEvent.get("method").asText()).isEqualTo("online");
        assertThat(paidEvent.get("occurredAt").asText()).isNotBlank();
        assertThat(paidEvent.propertyNames()).containsExactlyInAnyOrder(
                "fineId", "plate", "country", "zoneId", "siteId", "amount", "currency", "method", "occurredAt");
        Map<String, Object> paidFine = jdbc.queryForMap("select * from fines where id = ?", fineId);
        assertThat(paidFine.get("paid_method")).isEqualTo("online");
        assertThat(paidFine.get("paid_at")).isNotNull();
        assertThat(paidFine.get("paid_by")).isNull();
        Map<String, Object> audit = jdbc.queryForMap("select * from fine_actions where fine_id = ?", fineId);
        assertThat(audit.get("action")).isEqualTo("paid_online");
        assertThat(audit.get("actor_id")).isNull();
        assertThat(audit.get("details").toString()).contains("online");
    }

    @Test
    void anAutomaticFineFreezesItsEvidenceAndAnOpenDisputeHoldsTheFineUntilTheSystemOrAnOperatorEndsIt() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        UUID owner = UUID.randomUUID();
        jdbc.update("insert into identity.user_plates (user_id, plate) values (?, ?)", owner, plate);
        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);
        jdbc.update("insert into ingestion.detections (plate, zone_id, image_path, confidence) values (?, ?, 'snapshots/cam-1/flow.jpg', 0.88)", plate, zone);
        jdbc.update("update spot_violations set grace_until = now() - interval '1 minute' where plate = ?", plate);
        UUID fineId = UUID.fromString(awaitEvent("fine.issued", plate).get("fineId").asText());

        // frozen evidence, written with the fine
        Map<String, Object> evidence = jdbc.queryForMap("select * from fine_evidence where fine_id = ?", fineId);
        assertThat(evidence.get("violation_type")).isEqualTo("WRONG_PERMIT");
        assertThat(evidence.get("zone_address")).isEqualTo("Testgatan 1");
        assertThat(evidence.get("spot_number")).isEqualTo("A1");
        assertThat(evidence.get("rule_summary").toString()).contains("the spot requires a resident permit");
        assertThat(evidence.get("image_paths").toString()).contains("snapshots/cam-1/flow.jpg");
        assertThat(evidence.get("decision_basis")).isEqualTo("automatic");
        jdbc.update("update mapping.zones set address = 'Renamed street 9' where id = ?", zone);
        assertThat(jdbc.queryForObject("select zone_address from fine_evidence where fine_id = ?", String.class, fineId)).isEqualTo("Testgatan 1");

        // the driver disputes it: announced, and the fine cannot be marked as paid meanwhile
        var dispute = disputeService.open(fineId, DisputeChannel.DRIVER, owner, "I had a permit but it was not registered yet");
        JsonNode disputed = awaitEvent("fine.disputed", plate);
        assertThat(disputed.get("disputeId").asText()).isEqualTo(dispute.getId().toString());
        assertThat(disputed.get("channel").asText()).isEqualTo("driver");
        assertThat(disputed.propertyNames()).containsExactlyInAnyOrder("disputeId", "fineId", "plate", "country", "zoneId", "siteId", "channel", "occurredAt");
        assertThatThrownBy(() -> fineService.markPaidManually(fineId, "Paid at the counter", PaidMethod.CASH, UUID.randomUUID()))
                .isInstanceOf(ConflictException.class);

        // a payment that raced with the dispute is never refused: the fine stays paid, the system upholds the dispute
        payOnline(fineId);
        JsonNode decided = awaitEvent("fine.dispute.decided", plate);
        assertThat(decided.get("outcome").asText()).isEqualTo("upheld");
        assertThat(decided.get("userId").asText()).isEqualTo(owner.toString());
        assertThat(decided.propertyNames()).containsExactlyInAnyOrder("disputeId", "fineId", "plate", "country", "zoneId", "siteId", "userId", "outcome", "occurredAt", "decisionNote");
        assertThat(jdbc.queryForObject("select paid from fines where id = ?", Boolean.class, fineId)).isTrue();
        Map<String, Object> row = jdbc.queryForMap("select * from fine_disputes where id = ?", dispute.getId());
        assertThat(row.get("status")).isEqualTo("upheld");
        assertThat(row.get("decided_by_user_id")).isNull();
        assertThat(jdbc.queryForList("select action from fine_actions where fine_id = ? order by at, action", String.class, fineId))
                .containsExactlyInAnyOrder("dispute_opened", "paid_online", "dispute_upheld");
    }

    @Test
    void anOperatorVoidingTheFineThroughTheDisputeAnnouncesTheVoidBeforeTheDecision() {
        UUID fineId = insertFine(newPlate(), newZone("paid", null));
        UUID operator = UUID.randomUUID();
        var dispute = disputeService.open(fineId, DisputeChannel.OPERATOR, operator, "The customer called and explained");

        disputeService.decide(dispute.getId(), DisputeStatus.VOIDED, operator, "The delivery note proves the stop");
        assertThatThrownBy(() -> disputeService.decide(dispute.getId(), DisputeStatus.UPHELD, operator, "Changed my mind later"))
                .isInstanceOf(ConflictException.class);

        String plate = plateOf(fineId);
        JsonNode decided = awaitEvent("fine.dispute.decided", plate);
        assertThat(decided.get("outcome").asText()).isEqualTo("voided");
        assertThat(published("fine.voided", plate)).isEqualTo(1);
        assertThat(published("fine.dispute.decided", plate)).isEqualTo(1);
        int voidedAt = consumed.indexOf(consumed.stream().filter(m -> m.startsWith("fine.voided ") && m.contains(plate)).findFirst().orElseThrow());
        int decidedAt = consumed.indexOf(consumed.stream().filter(m -> m.startsWith("fine.dispute.decided ") && m.contains(plate)).findFirst().orElseThrow());
        assertThat(voidedAt).as("events of one fine leave in the order they were written").isLessThan(decidedAt);
        Map<String, Object> fine = jdbc.queryForMap("select * from fines where id = ?", fineId);
        assertThat(fine.get("void_reason")).isEqualTo("The delivery note proves the stop");
        assertThat(jdbc.queryForList("select action from fine_actions where fine_id = ?", String.class, fineId))
                .containsExactlyInAnyOrder("dispute_opened", "void", "dispute_voided");
    }

    @Test
    void everyEventGoesThroughTheOutboxAndIsMarkedPublishedOnceTheBrokerConfirmed() {
        String zone = newZone("no_parking", null);
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);

        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select count(*) from outbox_events where event_type = 'violation.created' and published_at is not null "
                        + "and payload like ?", Integer.class, "%" + plate + "%")).isEqualTo(1));
        Map<String, Object> row = jdbc.queryForMap("select * from outbox_events where payload like ?", "%" + plate + "%");
        assertThat(row.get("aggregate_type")).isEqualTo("violation");
        assertThat(row.get("topic")).isEqualTo("parkview.violation");
        assertThat(row.get("attempts")).isEqualTo(0);
    }

    private UUID insertFine(String plate, String zone) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, ?, ?, ?, 'overstay', 450, 'SEK')", id, plate, zone, zone);
        return id;
    }

    private String plateOf(UUID fineId) {
        return jdbc.queryForObject("select plate from fines where id = ?", String.class, fineId);
    }

    private void payOnline(UUID fineId) {
        payOnline(fineId, UUID.randomUUID().toString());
    }

    private void payOnline(UUID fineId, String paymentId) {
        feed.send("parkview.payment", "payment.completed.fine", Map.of(
                "paymentId", paymentId, "referenceId", fineId.toString(), "referenceType", "FINE",
                "amount", jdbc.queryForObject("select amount from fines where id = ?", java.math.BigDecimal.class, fineId),
                "currency", "SEK",
                "timestamp", System.currentTimeMillis()));
    }

    private long published(String eventType, String plate) {
        return consumed.stream().filter(m -> m.startsWith(eventType + " ") && m.contains("\"" + plate + "\"")).count();
    }

    @Test
    void aRepeatedPaymentEventDoesNotPublishFinePaidASecondTime() {
        UUID fineId = insertFine(newPlate(), newZone("paid", null));
        UUID otherFine = insertFine(newPlate(), newZone("paid", null));

        payOnline(fineId, "pay-same");
        awaitEvent("fine.paid", plateOf(fineId));
        payOnline(fineId, "pay-same");      // the same event delivered again
        payOnline(otherFine);
        // the payment queue is processed in order: once the other fine is announced the repeat has been handled
        awaitEvent("fine.paid", plateOf(otherFine));

        assertThat(published("fine.paid", plateOf(fineId))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from fine_actions where fine_id = ?", Integer.class, fineId)).isEqualTo(1);
    }

    @Test
    void aSecondPaymentForAnAlreadyPaidFineIsFlaggedForReviewOnceAndPublishesNothing() {
        UUID fineId = insertFine(newPlate(), newZone("paid", null));
        UUID marker = insertFine(newPlate(), newZone("paid", null));

        payOnline(fineId, "pay-1");
        awaitEvent("fine.paid", plateOf(fineId));
        payOnline(fineId, "pay-2");
        payOnline(fineId, "pay-2");
        payOnline(marker);
        awaitEvent("fine.paid", plateOf(marker));

        assertThat(published("fine.paid", plateOf(fineId))).isEqualTo(1);
        assertThat(jdbc.queryForList("select action from fine_actions where fine_id = ? order by action", String.class, fineId))
                .containsExactly("paid_online", "payment_needs_review");
    }

    @Test
    void anOperatorMarkingAFineAsPaidWritesTheRowsAndPublishesFinePaidAfterCommit() {
        String zone = newZone("paid", null);
        UUID fineId = insertFine(newPlate(), zone);
        UUID operator = UUID.randomUUID();

        fineService.markPaidManually(fineId, "Paid at the counter", PaidMethod.CASH, operator);
        fineService.markPaidManually(fineId, "Paid again", PaidMethod.TRANSFER, operator);
        // a late online payment of the same fine changes nothing either; its marker follows on the same queue
        UUID marker = insertFine(newPlate(), newZone("paid", null));
        payOnline(fineId);
        payOnline(marker);

        JsonNode event = awaitEvent("fine.paid", plateOf(fineId));
        awaitEvent("fine.paid", plateOf(marker));
        assertThat(event.get("method").asText()).isEqualTo("cash");
        assertThat(event.get("zoneId").asText()).isEqualTo(zone);
        assertThat(event.get("amount").decimalValue()).isEqualByComparingTo("450");
        assertThat(event.get("currency").asText()).isEqualTo("SEK");
        assertThat(published("fine.paid", plateOf(fineId))).isEqualTo(1);
        Map<String, Object> fine = jdbc.queryForMap("select * from fines where id = ?", fineId);
        assertThat(fine.get("paid")).isEqualTo(true);
        assertThat(fine.get("paid_method")).isEqualTo("cash");
        assertThat(fine.get("paid_by")).isEqualTo(operator);
        assertThat(fine.get("paid_at")).isNotNull();
        // the online payment that came after the manual one is a case for a refund, in the audit trail but not the mark-paid row
        Map<String, Object> audit = jdbc.queryForMap("select * from fine_actions where fine_id = ? and action = 'mark_paid'", fineId);
        assertThat(audit.get("action")).isEqualTo("mark_paid");
        assertThat(audit.get("actor_id")).isEqualTo(operator);
        assertThat(audit.get("reason")).isEqualTo("Paid at the counter");
        assertThat(audit.get("details").toString()).contains("cash");
    }

    @Test
    void voidingAFineWritesTheRowsPublishesFineVoidedAndBlocksLaterPayments() {
        UUID fineId = insertFine(newPlate(), newZone("paid", null));
        UUID operator = UUID.randomUUID();

        fineService.voidFine(fineId, "Plate misread", operator);
        fineService.voidFine(fineId, "Plate misread", operator);
        assertThatThrownBy(() -> fineService.markPaidManually(fineId, "Paid", PaidMethod.CASH, operator))
                .isInstanceOf(ConflictException.class);
        // a payment that raced with the void changes nothing; the marker's event proves it has been handled
        UUID marker = insertFine(newPlate(), newZone("paid", null));
        payOnline(fineId);
        payOnline(marker);

        JsonNode event = awaitEvent("fine.voided", plateOf(fineId));
        awaitEvent("fine.paid", plateOf(marker));
        assertThat(event.get("fineId").asText()).isEqualTo(fineId.toString());
        assertThat(event.propertyNames()).containsExactlyInAnyOrder("fineId", "plate", "country", "zoneId", "siteId", "occurredAt");
        assertThat(published("fine.voided", plateOf(fineId))).isEqualTo(1);
        assertThat(published("fine.paid", plateOf(fineId))).isZero();
        Map<String, Object> fine = jdbc.queryForMap("select * from fines where id = ?", fineId);
        assertThat(fine.get("voided_at")).isNotNull();
        assertThat(fine.get("void_reason")).isEqualTo("Plate misread");
        assertThat(fine.get("voided_by")).isEqualTo(operator);
        assertThat(fine.get("paid")).isEqualTo(false);
        // the void and the payment that raced with it are in the audit trail, the payment as a case for a refund
        assertThat(jdbc.queryForList("select action from fine_actions where fine_id = ? order by action", String.class, fineId))
                .containsExactly("payment_needs_review", "void");
    }

    @Test
    void aVoidAndAPaymentAtTheSameTimeLeaveExactlyOneOutcome() throws Exception {
        UUID fineId = insertFine(newPlate(), newZone("paid", null));
        int attempts = 8;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            boolean voidIt = i % 2 == 0;
            results.add(pool.submit(() -> {
                start.await();
                try {
                    if (voidIt) {
                        fineService.voidFine(fineId, "Plate misread", UUID.randomUUID());
                    } else {
                        fineService.markPaidManually(fineId, "Paid at the counter", PaidMethod.CASH, UUID.randomUUID());
                    }
                    return true;
                } catch (ConflictException e) {
                    return false;
                }
            }));
        }
        start.countDown();
        int succeeded = 0;
        for (Future<Boolean> result : results) {
            succeeded += result.get(30, TimeUnit.SECONDS) ? 1 : 0;
        }
        pool.shutdown();

        Map<String, Object> fine = jdbc.queryForMap("select paid, voided_at from fines where id = ?", fineId);
        boolean paid = (boolean) fine.get("paid");
        boolean voided = fine.get("voided_at") != null;
        assertThat(paid ^ voided).as("exactly one of paid / voided").isTrue();
        assertThat(succeeded).as("every command of the winning kind succeeds (idempotent), every other one conflicts").isEqualTo(attempts / 2);
        assertThat(jdbc.queryForObject("select count(*) from fine_actions where fine_id = ?", Integer.class, fineId)).isEqualTo(1);
        assertThat(awaitEvent(paid ? "fine.paid" : "fine.voided", plateOf(fineId)).get("fineId").asText()).isEqualTo(fineId.toString());
    }

    @Test
    void aVehicleThatWasNotSeenForTheStalePeriodIsNotFinedButResolvedAsLeft() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);
        jdbc.update("""
                update spot_violations set grace_until = now() - interval '1 minute',
                       last_seen_at = now() - interval '20 minutes' where plate = ?""", plate);

        assertThat(awaitEvent("violation.resolved", plate).get("reason").asText()).isEqualTo("LEFT");
        assertThat(jdbc.queryForObject("select count(*) from fines where plate = ?", Integer.class, plate)).isZero();
    }

    @Test
    void aCarThatLeftDuringTheGraceIsNotFinedAndTheSessionEndResolvesItAsLeftEvenWhenDeliveredTwice() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);
        // grace over, but last confirmed 5 minutes ago: older than the fine freshness (120 s), younger than the stale window (15 min)
        jdbc.update("""
                update spot_violations set grace_until = now() - interval '1 minute',
                       last_seen_at = now() - interval '5 minutes' where plate = ?""", plate);

        awaitProcessed();   // several fine sweeps (300 ms) have run since the update
        assertThat(jdbc.queryForObject("select count(*) from fines where plate = ?", Integer.class, plate)).isZero();
        assertThat(violationRow(plate).get("resolved_at")).as("still open until the session ends").isNull();

        for (int i = 0; i < 2; i++) {
            feed.send("parkview.session", "session.ended", Map.of(
                    "sessionId", UUID.randomUUID().toString(), "plate", plate, "zoneId", zone,
                    "endedAt", java.time.Instant.now().toString(), "occurredAt", java.time.Instant.now().toString(), "cost", 0, "currency", "SEK"));
        }

        assertThat(awaitEvent("violation.resolved", plate).get("reason").asText()).isEqualTo("LEFT");
        awaitProcessed();
        assertThat(violationRow(plate).get("resolution_reason")).isEqualTo("LEFT");
        assertThat(jdbc.queryForObject("select count(*) from fines where plate = ?", Integer.class, plate)).isZero();
        assertThat(consumed.stream().filter(m -> m.startsWith("violation.resolved") && m.contains(plate)).count())
                .as("the redelivered session.ended resolved nothing a second time").isEqualTo(1);
    }

    @Test
    void aSessionEndNeverTouchesAViolationThatAlreadyHasAFine() {
        String zone = newZone("permit", "resident");
        String plate = newPlate();
        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);
        jdbc.update("update spot_violations set grace_until = now() - interval '1 minute' where plate = ?", plate);
        awaitEvent("fine.issued", plate);

        feed.send("parkview.session", "session.ended", Map.of(
                "plate", plate, "zoneId", zone, "endedAt", java.time.Instant.now().plusSeconds(5).toString()));
        awaitProcessed();

        assertThat(violationRow(plate).get("resolved_at")).isNull();
        assertThat(violationRow(plate).get("fine_issued_at")).isNotNull();
    }

    @Test
    void anObservationOlderThanTheMaximumAgeIsDroppedWhileAFreshOneOfTheSameCarIsNot() {
        String zone = newZone("no_parking", null);
        String stale = newPlate();
        feed.send("parkview.vehicle", "vehicle.detected", Map.of(
                "cameraId", "cam-1", "zoneId", zone, "plate", stale, "vehiclePolygon", VEHICLE_IN_SPOT,
                "iou", 1.0, "confidence", 0.9, "timestamp", System.currentTimeMillis() - 20 * 60_000L));

        awaitProcessed();
        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, stale)).isZero();

        detect(zone, stale, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", stale);
    }

    @Test
    void aVoidedSessionDoesNotMakeAnOverstay() {
        String zone = newZone("paid", null);
        jdbc.update("update mapping.zones set max_minutes = 60 where id = ?", zone);
        String plate = newPlate();
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at, voided_at) values (?, ?, now() - interval '90 minutes', now())", plate, zone);

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitProcessed();

        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, plate)).isZero();
    }

    @Test
    void aZoneRuleForTrucksOnlyHitsTrucksAndUsesTheDetectorClass() {
        String zone = newZone("paid", null);
        jdbc.update("""
                insert into mapping.zone_rules (zone_id, label, priority, vehicle_types, no_parking)
                values (?, 'No trucks', 10, '{truck}', true)""", zone);
        String car = newPlate();
        String truck = newPlate();

        detect(zone, car, "car");
        detect(zone, truck, "truck");

        JsonNode created = awaitEvent("violation.created", truck);
        assertThat(created.get("violationType").asText()).isEqualTo("NO_PARKING");
        assertThat(created.get("graceMinutes").asInt()).isEqualTo(5);
        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, car)).isZero();
    }

    @Test
    void aStayLongerThanTheZoneLimitBecomesAnOverstayAndALaterTypeChangeResolvesIt() {
        String zone = newZone("paid", null);
        jdbc.update("update mapping.zones set max_minutes = 60 where id = ?", zone);
        String plate = newPlate();
        jdbc.update("insert into sessions.sessions (plate, zone_id, started_at) values (?, ?, now() - interval '90 minutes')", plate, zone);

        detect(zone, plate, VEHICLE_IN_SPOT);

        JsonNode created = awaitEvent("violation.created", plate);
        assertThat(created.get("violationType").asText()).isEqualTo("OVERSTAY");
        assertThat(created.get("graceMinutes").asInt()).isEqualTo(5);
        assertThat(violationRow(plate).get("violation_type")).isEqualTo("OVERSTAY");

        jdbc.update("update sessions.sessions set ended_at = now() where plate = ?", plate);
        detect(zone, plate, VEHICLE_IN_SPOT);

        assertThat(awaitEvent("violation.resolved", plate).get("reason").asText()).isEqualTo("CORRECTED");
    }

    @Test
    void anEvSpotCannotBeJudgedWhenTheRegistryIsUnreachable() {
        String zone = newZone("ev", null);
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitProcessed();

        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = ?", Integer.class, plate)).isZero();
    }

    @Test
    void theFineEventCarriesTheViolationTypeAndAWrongVehicleTypeFineIsAccepted() {
        String zone = newZone("no_parking", null);
        String plate = newPlate();

        detect(zone, plate, VEHICLE_IN_SPOT);
        awaitEvent("violation.created", plate);
        jdbc.update("update spot_violations set grace_until = now() - interval '1 minute' where plate = ?", plate);

        JsonNode fine = awaitEvent("fine.issued", plate);

        assertThat(fine.get("violationType").asText()).isEqualTo("NO_PARKING");
        assertThat(fine.get("sessionId").isNull()).isTrue();
        jdbc.update("insert into fines (plate, site_id, zone_id, reason, amount, currency) values (?, ?, ?, 'wrong_vehicle_type', 700, 'SEK')", plate, zone, zone);
        jdbc.update("""
                insert into spot_violations (spot_id, site_id, zone_id, plate, violation_type, grace_until)
                values (gen_random_uuid(), ?, ?, ?, 'WRONG_VEHICLE_TYPE', now())""", zone, zone, plate);
    }

    @Test
    void invalidVehicleDetectedPayloadsAreRefusedForGoodAndCreateNothing() {
        // the dead letter itself (<topic>.rule-service.dlt) is the platform's: here the listener must refuse the record as invalid, which the error handler does not retry
        String marker = "bad-" + UUID.randomUUID();

        assertThatThrownBy(() -> feed.send("parkview.vehicle", "vehicle.detected", Map.of("cameraId", marker, "plate", "ABC123")))
                .isInstanceOf(InvalidEventException.class);

        awaitProcessed();   // a valid event after the bad one is handled, so the service did not stop on the bad record
    }
}
