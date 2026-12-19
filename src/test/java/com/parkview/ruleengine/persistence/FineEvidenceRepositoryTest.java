package com.parkview.ruleengine.persistence;

import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.FineEvidence;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.domain.value.AppliedRule;
import com.parkview.ruleengine.repository.FineEvidenceRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The evidence table against the real Liquibase schema: round trip, and that it can never be changed - by the entity or by SQL. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class FineEvidenceRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withInitScript("test-schema.sql");

    private static final Instant DETECTED = Instant.parse("2026-10-09T09:45:00Z");
    private static final Instant ISSUED = Instant.parse("2026-10-09T10:00:00Z");

    @Autowired
    FineEvidenceRepository evidence;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    EntityManager em;

    private UUID fineId;
    private Fine fine;
    private Violation violation;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate fine_evidence, fines cascade");
        fineId = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency, issued_at) values (?, 'ABC123', 'z1', 'z1', 'overstay', 450, 'SEK', ?)",
                fineId, java.sql.Timestamp.from(ISSUED));
        violation = Violation.open(UUID.randomUUID(), "z1", "z1", "ABC123", null, ViolationType.OVERSTAY, DETECTED,
                DETECTED.plus(Duration.ofMinutes(5)));
        ReflectionTestUtils.setField(violation, "id", UUID.randomUUID());
        fine = Fine.issue(violation, new BigDecimal("450"), "SEK", null, ISSUED);
        ReflectionTestUtils.setField(fine, "id", fineId);
    }

    private FineEvidence save(List<String> detectionIds, List<String> images, BigDecimal confidence) {
        return tx.execute(status -> evidence.save(FineEvidence.of(fine, violation, "Storgatan 1", "Storgatan 1", "A1",
                "The stay limit is 60 minutes (the limit of the zone) and the parking session had lasted longer.",
                detectionIds, images, confidence)));
    }

    @Test
    void theRulesThatDecidedItRoundTripAsDataAndAnOldRowHasNone() {
        var rule = new AppliedRule(UUID.randomUUID(), "no_parking", "site", null, "Night ban", 10, List.of("car", "ev"), null, List.of(1, 2, 3), "22:00", "06:00", false, null, true);
        tx.executeWithoutResult(status -> evidence.save(FineEvidence.of(fine, violation, "Storgatan 1", "Storgatan 1", "A1", "text", List.of(rule),
                List.of(), List.of(), null)));

        assertThat(evidence.findById(fineId).orElseThrow().getAppliedRules()).containsExactly(rule);

        // a row from before the column existed is null, not empty: "not recorded" differs from "no rule decided it"
        UUID oldFine = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency, issued_at) values (?, 'ABC123', 'z1', 'z1', 'overstay', 450, 'SEK', ?)",
                oldFine, java.sql.Timestamp.from(ISSUED));
        jdbc.update("insert into fine_evidence (fine_id, plate, site_id, violation_type, violation_id, rule_summary, grace_minutes, violation_detected_at, "
                + "grace_expired_at, issued_at) values (?, 'ABC123', 'z1', 'OVERSTAY', ?, 'text', 5, ?, ?, ?)",
                oldFine, UUID.randomUUID(), java.sql.Timestamp.from(DETECTED), java.sql.Timestamp.from(DETECTED), java.sql.Timestamp.from(ISSUED));
        assertThat(evidence.findById(oldFine).orElseThrow().getAppliedRules()).isNull();
    }

    @Test
    void anEvidenceRowRoundTripsWithItsArraysAndTimestamps() {
        String detection = UUID.randomUUID().toString();
        save(List.of(detection), List.of("snapshots/cam-1/a.jpg", "snapshots/cam-1/b.jpg"), new BigDecimal("0.8700"));

        FineEvidence loaded = evidence.findById(fineId).orElseThrow();

        assertThat(loaded.getPlate()).isEqualTo("ABC123");
        assertThat(loaded.getZoneId()).isEqualTo("z1");
        assertThat(loaded.getZoneAddress()).isEqualTo("Storgatan 1");
        assertThat(loaded.getSpotId()).isEqualTo(violation.getSpotId());
        assertThat(loaded.getSpotNumber()).isEqualTo("A1");
        assertThat(loaded.getViolationType()).isEqualTo("OVERSTAY");
        assertThat(loaded.getViolationId()).isEqualTo(violation.getId());
        assertThat(loaded.getGraceMinutes()).isEqualTo(5);
        assertThat(loaded.getViolationDetectedAt()).isEqualTo(DETECTED);
        assertThat(loaded.getGraceExpiredAt()).isEqualTo(DETECTED.plus(Duration.ofMinutes(5)));
        assertThat(loaded.getIssuedAt()).isEqualTo(ISSUED);
        assertThat(loaded.getDetectionIds()).containsExactly(detection);
        assertThat(loaded.getImagePaths()).containsExactly("snapshots/cam-1/a.jpg", "snapshots/cam-1/b.jpg");
        assertThat(loaded.getMinConfidence()).isEqualByComparingTo("0.87");
        assertThat(loaded.getDecisionBasis()).isEqualTo("automatic");
        assertThat(jdbc.queryForObject("select jsonb_array_length(image_paths) from fine_evidence where fine_id = ?", Integer.class, fineId)).isEqualTo(2);
    }

    @Test
    void noDetectionsAndNoConfidenceAreStoredAsEmptyArraysAndNull() {
        save(List.of(), List.of(), null);

        FineEvidence loaded = evidence.findById(fineId).orElseThrow();

        assertThat(loaded.getDetectionIds()).isEmpty();
        assertThat(loaded.getImagePaths()).isEmpty();
        assertThat(loaded.getMinConfidence()).isNull();
    }

    @Test
    void aFineWithoutEvidenceHasNoRow() {
        assertThat(evidence.findById(fineId)).isEmpty();
        assertThat(evidence.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void theDatabaseRejectsEveryUpdateAndDeleteOfAnEvidenceRow() {
        save(List.of(), List.of("snapshots/cam-1/a.jpg"), null);

        assertThatThrownBy(() -> jdbc.update("update fine_evidence set rule_summary = 'edited' where fine_id = ?", fineId))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fine_evidence is immutable");
        assertThatThrownBy(() -> jdbc.update("update fine_evidence set image_paths = '[]'::jsonb")).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from fine_evidence where fine_id = ?", fineId)).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from fine_evidence")).hasMessageContaining("immutable");

        assertThat(evidence.findById(fineId).orElseThrow().getRuleSummary()).startsWith("The stay limit is 60 minutes");
        assertThat(evidence.findById(fineId).orElseThrow().getImagePaths()).hasSize(1);
    }

    @Test
    void theRetentionSettingAllowsReplacingOnlyPlateAndReferencesAndNeverADelete() {
        save(List.of(UUID.randomUUID().toString()), List.of("snapshots/cam-1/a.jpg"), null);

        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select set_config('parkview.retention', 'on', true)", String.class);
            assertThat(jdbc.update("update fine_evidence set plate = 'ANONYMISED', image_paths = '[]'::jsonb, detection_ids = '[]'::jsonb "
                    + "where fine_id = ?", fineId)).isEqualTo(1);
        });

        FineEvidence loaded = evidence.findById(fineId).orElseThrow();
        assertThat(loaded.getPlate()).isEqualTo("ANONYMISED");
        assertThat(loaded.getImagePaths()).isEmpty();
        assertThat(loaded.getDetectionIds()).isEmpty();
        assertThat(loaded.getRuleSummary()).startsWith("The stay limit is 60 minutes");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select set_config('parkview.retention', 'on', true)", String.class);
            jdbc.update("update fine_evidence set rule_summary = 'edited' where fine_id = ?", fineId);
        })).hasMessageContaining("fine_evidence is immutable");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select set_config('parkview.retention', 'on', true)", String.class);
            jdbc.update("delete from fine_evidence where fine_id = ?", fineId);
        })).hasMessageContaining("fine_evidence is immutable");
        // the setting was local to the transactions above: outside of them the guard is closed again
        assertThatThrownBy(() -> jdbc.update("update fine_evidence set plate = 'X' where fine_id = ?", fineId))
                .hasMessageContaining("immutable");
    }

    @Test
    void aViolationHasAtMostOneEvidenceRow() {
        save(List.of(), List.of(), null);
        UUID other = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, 'ABC123', 'z1', 'z1', 'overstay', 450, 'SEK')", other);
        ReflectionTestUtils.setField(fine, "id", other);

        assertThatThrownBy(() -> save(List.of(), List.of(), null)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void onlyAKnownViolationTypeIsAccepted() {
        UUID other = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, 'XYZ999', 'z1', 'z1', 'overstay', 450, 'SEK')", other);

        assertThatThrownBy(() -> jdbc.update("insert into fine_evidence (fine_id, plate, site_id, zone_id, violation_type, violation_id, rule_summary, "
                + "grace_minutes, violation_detected_at, grace_expired_at, issued_at) "
                + "values (?, 'XYZ999', 'z1', 'z1', 'PARKING', gen_random_uuid(), 'x', 1, now(), now(), now())", other))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fine_evidence_violation_type_check");
    }

    @Test
    void changingTheEntityNeverReachesTheDatabase() {
        save(List.of(), List.of(), null);

        tx.executeWithoutResult(status -> {
            FineEvidence managed = evidence.findById(fineId).orElseThrow();
            ReflectionTestUtils.setField(managed, "ruleSummary", "edited in memory");
            ReflectionTestUtils.setField(managed, "plate", "ZZZ999");
            em.flush();
        });

        assertThat(jdbc.queryForObject("select rule_summary from fine_evidence where fine_id = ?", String.class, fineId))
                .startsWith("The stay limit is 60 minutes");
        assertThat(jdbc.queryForObject("select plate from fine_evidence where fine_id = ?", String.class, fineId)).isEqualTo("ABC123");
    }

    @Test
    void theRepositoryOffersNoUpdateOrDeleteApi() {
        assertThat(FineEvidenceRepository.class.getMethods()).extracting(java.lang.reflect.Method::getName)
                .containsExactlyInAnyOrder("save", "findById");
    }

    @Test
    void evidenceBelongsToAnExistingFineAndPinsIt() {
        UUID unknown = UUID.randomUUID();
        ReflectionTestUtils.setField(fine, "id", unknown);
        assertThatThrownBy(() -> save(List.of(), List.of(), null)).isInstanceOf(DataIntegrityViolationException.class);

        ReflectionTestUtils.setField(fine, "id", fineId);
        save(List.of(), List.of(), null);
        assertThatThrownBy(() -> jdbc.update("delete from fines where id = ?", fineId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void onlyAutomaticIsAKnownDecisionBasis() {
        UUID other = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, 'XYZ999', 'z1', 'z1', 'overstay', 450, 'SEK')", other);

        assertThatThrownBy(() -> jdbc.update("insert into fine_evidence (fine_id, plate, site_id, zone_id, violation_type, violation_id, rule_summary, "
                + "grace_minutes, violation_detected_at, grace_expired_at, issued_at, decision_basis) "
                + "values (?, 'XYZ999', 'z1', 'z1', 'OVERSTAY', gen_random_uuid(), 'x', 1, now(), now(), now(), 'manual')", other))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fine_evidence_decision_basis_check");
    }
}
