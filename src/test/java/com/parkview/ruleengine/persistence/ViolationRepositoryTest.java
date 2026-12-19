package com.parkview.ruleengine.persistence;

import com.parkview.ruleengine.domain.Fine;
import com.parkview.ruleengine.domain.type.ResolutionReason;
import com.parkview.ruleengine.domain.Violation;
import com.parkview.ruleengine.domain.type.ViolationType;
import com.parkview.ruleengine.repository.FineRepository;
import com.parkview.ruleengine.repository.ViolationRepository;
import com.parkview.ruleengine.service.TestFixtures;
import com.parkview.ruleengine.service.fine.FineIssuingService;
import com.parkview.ruleengine.service.violation.ViolationJobs;
import com.parkview.ruleengine.service.violation.ViolationResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs the real Liquibase changelog against Postgres 16: the DB-level invariants are what is under test. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ViolationRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withInitScript("test-schema.sql");

    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");
    private static final Instant SEEN_SINCE = NOW.minus(Duration.ofMinutes(15));

    @Autowired
    ViolationRepository violations;
    @Autowired
    FineRepository fines;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager transactionManager;

    TransactionTemplate tx;
    final UUID spot = UUID.randomUUID();

    @BeforeEach
    void clean() {
        jdbc.execute("truncate fine_evidence, fines cascade");
        tx = new TransactionTemplate(transactionManager);
    }

    private Violation open(String plate, UUID spotId, ViolationType type, Instant detectedAt, Instant graceUntil) {
        return violations.saveAndFlush(Violation.open(spotId, "z1", "z1", plate, null, type, detectedAt, graceUntil));
    }

    /** Gives each violation a fine of its own, the way markFined does: fine_id and fine_issued_at together. */
    private void markFinedInDatabase(UUID... violationIds) {
        for (UUID violationId : violationIds) {
            UUID fineId = UUID.randomUUID();
            jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, 'ABC123', 'z1', 'z1', 'overstay', 450, 'SEK')",
                    fineId);
            jdbc.update("update spot_violations set fine_id = ?, fine_issued_at = now() where id = ?", fineId, violationId);
        }
    }

    @Test
    void theRulesThatDecidedAViolationAreKeptAsDataAndNoneKnownStaysNull() {
        var rule = new com.parkview.ruleengine.domain.value.AppliedRule(UUID.randomUUID(), "max_minutes", "zone", "z1", "Limit", 100, List.of(), null,
                List.of(1, 2, 3, 4, 5, 6, 7), "00:00", "23:59", true, 60, false);
        Instant now = Instant.parse("2026-10-09T09:45:00Z");
        Violation withRules = violations.saveAndFlush(Violation.open(UUID.randomUUID(), "z1", "z1", "RULE11", "SE", null, ViolationType.OVERSTAY, now,
                now.plusSeconds(300), "text", List.of(rule), null));
        Violation withNone = violations.saveAndFlush(Violation.open(UUID.randomUUID(), "z1", "z1", "RULE22", "SE", null, ViolationType.NO_PARKING, now,
                now.plusSeconds(300), "text", List.of(), null));
        Violation unknown = open("RULE33", UUID.randomUUID(), ViolationType.NO_PARKING, now, now.plusSeconds(300));

        assertThat(violations.findById(withRules.getId()).orElseThrow().getAppliedRules()).containsExactly(rule);
        assertThat(violations.findById(withNone.getId()).orElseThrow().getAppliedRules()).isEmpty();
        assertThat(violations.findById(unknown.getId()).orElseThrow().getAppliedRules()).isNull();
        assertThat(jdbc.queryForObject("select applied_rules::text from spot_violations where id = ?", String.class, withNone.getId())).isEqualTo("[]");
    }

    @Test
    void oneFineBelongsToOneViolationAndFineIdAndIssuedAtComeTogether() {
        Violation first = due("PAIR11");
        Violation second = due("PAIR22");
        UUID fineId = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, 'PAIR11', 'z1', 'z1', 'overstay', 450, 'SEK')", fineId);
        jdbc.update("update spot_violations set fine_id = ?, fine_issued_at = now() where id = ?", fineId, first.getId());

        assertThatThrownBy(() -> jdbc.update("update spot_violations set fine_id = ?, fine_issued_at = now() where id = ?", fineId, second.getId()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("spot_violations_fine_uq");
        assertThatThrownBy(() -> jdbc.update("update spot_violations set fine_issued_at = now() where id = ?", second.getId()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("spot_violations_fine_paired_check");
        assertThatThrownBy(() -> jdbc.update("update spot_violations set fine_id = ?, fine_issued_at = now() where id = ?",
                UUID.randomUUID(), second.getId()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("spot_violations_fine_fk");
    }

    private Violation due(String plate) {
        return open(plate, spot, ViolationType.WRONG_PERMIT, NOW.minusSeconds(600), NOW.minusSeconds(60));
    }

    @Test
    void openViolationIsStoredWithUppercaseTypeAndLastSeen() {
        Violation v = open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        assertThat(jdbc.queryForObject("select violation_type from spot_violations where id = ?", String.class, v.getId()))
                .isEqualTo("WRONG_PERMIT");
        Violation loaded = violations.findById(v.getId()).orElseThrow();
        assertThat(loaded.getLastSeenAt()).isEqualTo(NOW);
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.isActive()).isTrue();
    }

    @Test
    void secondOpenViolationForSamePlateSpotAndTypeIsRejectedByTheDatabase() {
        open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        assertThatThrownBy(() -> open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theUniqueIndexOnlyCoversOpenViolationsOfTheSameKey() {
        Violation first = open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        open("ABC123", spot, ViolationType.BOUNDARY_EXCEEDED, NOW, NOW.plusSeconds(600));
        open("ABC123", UUID.randomUUID(), ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        open("XYZ789", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        tx.executeWithoutResult(s -> violations.resolveIfActive(first.getId(), ResolutionReason.CORRECTED, NOW));
        open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        assertThat(jdbc.queryForObject("select count(*) from spot_violations where plate = 'ABC123'", Integer.class)).isEqualTo(4);
    }

    @Test
    void aFinedViolationDoesNotBlockANewOneEither() {
        Violation first = open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        markFinedInDatabase(first.getId());

        open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
    }

    @Test
    void resolveIfActiveIsAtomicAndRefusesFinedOrResolvedRows() {
        Violation v = open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        int first = resolve(v.getId(), ResolutionReason.LEFT);
        int second = resolve(v.getId(), ResolutionReason.MANUAL);

        assertThat(first).isEqualTo(1);
        assertThat(second).isZero();
        Violation loaded = violations.findById(v.getId()).orElseThrow();
        assertThat(loaded.getResolutionReason()).isEqualTo(ResolutionReason.LEFT);
        assertThat(loaded.getResolvedAt()).isEqualTo(NOW);

        Violation fined = due("FINED1");
        markFinedInDatabase(fined.getId());
        assertThat(resolve(fined.getId(), ResolutionReason.MANUAL)).isZero();
    }

    @Test
    void touchOnlyMovesLastSeenForward() {
        Violation v = open("ABC123", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        assertThat(touch(v.getId(), NOW.plusSeconds(30))).isEqualTo(1);
        assertThat(touch(v.getId(), NOW.plusSeconds(10))).isZero();

        assertThat(violations.findById(v.getId()).orElseThrow().getLastSeenAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void claimDueReturnsOnlyDueFreshActiveViolations() {
        Violation due = due("DUE111");
        Violation notYetDue = open("LATE11", spot, ViolationType.NO_PARKING, NOW, NOW.plusSeconds(600));
        Violation stale = open("STALE1", spot, ViolationType.NO_PARKING, NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofHours(1)));
        Violation resolved = due("RESOL1");
        jdbc.update("update spot_violations set resolved_at = now() where id = ?", resolved.getId());

        assertThat(claim(due.getId())).isPresent();
        assertThat(claim(notYetDue.getId())).isEmpty();
        assertThat(claim(stale.getId())).isEmpty();
        assertThat(claim(resolved.getId())).isEmpty();
        assertThat(violations.findDueForFine(NOW, SEEN_SINCE, PageRequest.of(0, 10))).containsExactly(due.getId());
    }

    @Test
    void aDeferredViolationIsNeitherListedNorClaimedBeforeItsRetryTimeAndBothAfterwards() {
        Violation deferred = due("DEFER1");
        Violation other = due("OTHER1");

        int updated = tx.execute(s -> violations.deferFining(deferred.getId(), NOW.plusSeconds(900)));
        assertThat(updated).isEqualTo(1);

        assertThat(violations.findDueForFine(NOW, SEEN_SINCE, PageRequest.of(0, 10))).containsExactly(other.getId());
        assertThat(claim(deferred.getId())).isEmpty();
        assertThat(claim(other.getId())).isPresent();
        assertThat(violations.findById(deferred.getId()).orElseThrow().getFiningRetryAt()).isEqualTo(NOW.plusSeconds(900));

        // exactly at the retry time and later the violation is a candidate again
        assertThat(violations.findDueForFine(NOW.plusSeconds(900), SEEN_SINCE, PageRequest.of(0, 10)))
                .containsExactlyInAnyOrder(deferred.getId(), other.getId());
        assertThat(tx.<Optional<Violation>>execute(s -> violations.claimDue(deferred.getId(), NOW.plusSeconds(900), SEEN_SINCE))).isPresent();
    }

    @Test
    void twentyFiveUnfineableViolationsAtTheHeadDoNotPreventAFineableOneFromBeingFinedInTheSameSweep() {
        Instant detected = NOW.minusSeconds(100);
        for (int i = 0; i < 25; i++) {
            // the oldest grace first: these fill the head of the sweep order (batch size 20)
            open("BAD%03d".formatted(i), spot, ViolationType.WRONG_PERMIT, detected, NOW.minusSeconds(3000 - i));
        }
        open("GOOD01", spot, ViolationType.WRONG_PERMIT, detected, NOW.minusSeconds(10));

        List<String> attempts = new ArrayList<>();
        FineIssuingService fineIssuing = mock(FineIssuingService.class);
        when(fineIssuing.issueFine(any())).thenAnswer(invocation -> {
            Violation attempted = invocation.getArgument(0);
            attempts.add(attempted.getPlate());
            // only GOOD01 can be fined: the site of the others has no currency
            return attempted.getPlate().equals("GOOD01") ? Optional.of(mock(Fine.class)) : Optional.<Fine>empty();
        });
        ViolationJobs jobs = new ViolationJobs(violations, mock(ViolationResolver.class), fineIssuing, TestFixtures.properties(),
                Clock.fixed(NOW, ZoneOffset.UTC), new TransactionTemplate(transactionManager));

        jobs.issueDueFines();

        assertThat(attempts).as("every violation was tried exactly once, the fineable one included").hasSize(26).contains("GOOD01");
        assertThat(jdbc.queryForObject("select count(*) from spot_violations where fining_retry_at = ?", Integer.class,
                java.sql.Timestamp.from(NOW.plus(TestFixtures.FINING_RETRY_DELAY)))).isEqualTo(25);

        // the next sweep within the delay does not try the unfineable ones again (no ERROR per minute)
        attempts.clear();
        jobs.issueDueFines();

        assertThat(attempts).containsExactly("GOOD01");
    }

    @Test
    void theReminderGoesToAViolationWhoseGraceEndsSoonAndOnlyOnce() {
        Violation soon = open("SOON01", spot, ViolationType.WRONG_PERMIT, NOW.minusSeconds(60), NOW.plusSeconds(90));
        Violation later = open("LATE01", spot, ViolationType.NO_PARKING, NOW.minusSeconds(60), NOW.plusSeconds(900));
        Violation passed = open("PAST01", spot, ViolationType.OVERSTAY, NOW.minusSeconds(60), NOW.minusSeconds(5));
        Instant seenSince = NOW.minusSeconds(120);
        Instant until = NOW.plusSeconds(120);

        assertThat(violations.findDueForReminder(NOW, until, seenSince, PageRequest.of(0, 10))).containsExactly(soon.getId());
        assertThat(claimReminder(soon.getId(), NOW)).isEqualTo(1);
        // claimed: neither the query nor a second claim (another instance, a retry) gets it again
        assertThat(violations.findDueForReminder(NOW, until, seenSince, PageRequest.of(0, 10))).isEmpty();
        assertThat(claimReminder(soon.getId(), NOW)).isZero();
        // a violation outside the window, or whose grace has passed, cannot be claimed
        assertThat(claimReminder(later.getId(), NOW.plusSeconds(1))).isEqualTo(1);
        assertThat(claimReminder(passed.getId(), NOW)).isZero();
    }

    @Test
    void noReminderForAViolationThatWasFinedResolvedOrNotSeenLately() {
        Violation fined = open("FIN001", spot, ViolationType.WRONG_PERMIT, NOW.minusSeconds(60), NOW.plusSeconds(60));
        markFinedInDatabase(fined.getId());
        Violation resolved = open("RES001", spot, ViolationType.NO_PARKING, NOW.minusSeconds(60), NOW.plusSeconds(60));
        assertThat(resolve(resolved.getId(), ResolutionReason.CORRECTED)).isEqualTo(1);
        Violation gone = open("GON001", spot, ViolationType.OVERSTAY, NOW.minusSeconds(60), NOW.plusSeconds(60));
        jdbc.update("update spot_violations set last_seen_at = ? where id = ?", java.sql.Timestamp.from(NOW.minusSeconds(600)), gone.getId());

        assertThat(violations.findDueForReminder(NOW, NOW.plusSeconds(120), NOW.minusSeconds(120), PageRequest.of(0, 10))).isEmpty();
        assertThat(claimReminder(fined.getId(), NOW)).isZero();
        assertThat(claimReminder(resolved.getId(), NOW)).isZero();
    }

    private int claimReminder(UUID id, Instant at) {
        return tx.execute(s -> violations.markReminded(id, at));
    }

    private int resolve(UUID id, ResolutionReason reason) {
        return tx.execute(s -> violations.resolveIfActive(id, reason, NOW));
    }

    private int touch(UUID id, Instant at) {
        return tx.execute(s -> violations.touch(id, at));
    }

    private Optional<Violation> claim(UUID id) {
        return tx.execute(s -> violations.claimDue(id, NOW, SEEN_SINCE));
    }

    @Test
    void aClaimedRowIsSkippedByAConcurrentClaimInsteadOfBlocking() throws Exception {
        Violation v = due("LOCK11");

        tx.executeWithoutResult(first -> {
            assertThat(violations.claimDue(v.getId(), NOW, SEEN_SINCE)).isPresent();

            Optional<Violation> concurrent = CompletableFuture
                    .supplyAsync(() -> new TransactionTemplate(transactionManager)
                            .execute(s -> violations.claimDue(v.getId(), NOW, SEEN_SINCE)))
                    .orTimeout(10, TimeUnit.SECONDS)
                    .join();

            assertThat(concurrent).as("row locked by the first transaction").isEmpty();
        });

        assertThat(claim(v.getId())).as("free again after the first transaction ended").isPresent();
    }

    @Test
    void aViolationFinedByTheFirstClaimerIsNotClaimedAgain() {
        Violation v = due("ONCE11");

        tx.executeWithoutResult(s -> {
            Violation claimed = violations.claimDue(v.getId(), NOW, SEEN_SINCE).orElseThrow();
            Fine fine = fines.save(Fine.issue(claimed, new BigDecimal("700"), "SEK", null, NOW));
            claimed.markFined(fine.getId(), NOW);
        });

        assertThat(claim(v.getId())).isEmpty();
        Violation loaded = violations.findById(v.getId()).orElseThrow();
        assertThat(loaded.getFineId()).isNotNull();
        assertThat(loaded.getFineIssuedAt()).isEqualTo(NOW);
        assertThat(violations.findActive("SE", "ONCE11", spot, ViolationType.WRONG_PERMIT)).isEmpty();
    }

    private Violation openIn(String country, String plate) {
        return violations.saveAndFlush(Violation.open(spot, "z1", "z1", plate, country, null, ViolationType.WRONG_PERMIT,
                NOW.minusSeconds(600), NOW.minusSeconds(60), null, null));
    }

    @Test
    void theSameTextInTwoCountriesIsTwoOpenViolationsInTheSameSpot() {
        Violation swedish = openIn("SE", "AB1234");
        Violation norwegian = openIn("NO", "AB1234");

        assertThat(swedish.getCountry()).isEqualTo("SE");
        assertThat(norwegian.getCountry()).isEqualTo("NO");
        assertThat(violations.findActive("SE", "AB1234", spot, ViolationType.WRONG_PERMIT)).map(Violation::getId).contains(swedish.getId());
        assertThat(violations.findActive("NO", "AB1234", spot, ViolationType.WRONG_PERMIT)).map(Violation::getId).contains(norwegian.getId());
        assertThat(violations.findActive("DK", "AB1234", spot, ViolationType.WRONG_PERMIT)).isEmpty();
        assertThat(violations.findByCountryAndPlate("NO", "AB1234", PageRequest.of(0, 10)).getContent())
                .extracting(Violation::getId).containsExactly(norwegian.getId());
        assertThat(violations.findActiveByPlateAndZone("SE", "AB1234", "z1")).extracting(Violation::getId).containsExactly(swedish.getId());
    }

    @Test
    void aSecondOpenViolationOfThePlateOfTheSameCountryInTheSameSpotIsRefused() {
        openIn("NO", "AB1234");

        assertThatThrownBy(() -> openIn("NO", "AB1234"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("spot_violations_open_uq");
    }

    @Test
    void aFineCarriesTheCountryOfItsViolationAndTheSameTextInTwoCountriesIsTwoFines() {
        Violation swedish = openIn("SE", "AB1234");
        Violation norwegian = openIn("NO", "AB1234");

        Fine swedishFine = tx.execute(s -> fines.save(Fine.issue(swedish, new BigDecimal("700"), "SEK", null, NOW)));
        Fine norwegianFine = tx.execute(s -> fines.save(Fine.issue(norwegian, new BigDecimal("700"), "SEK", null, NOW)));

        assertThat(jdbc.queryForObject("select country from fines where id = ?", String.class, swedishFine.getId())).isEqualTo("SE");
        assertThat(jdbc.queryForObject("select country from fines where id = ?", String.class, norwegianFine.getId())).isEqualTo("NO");
        assertThat(fines.findByCountryAndPlate("NO", "AB1234", PageRequest.of(0, 10)).getContent())
                .extracting(Fine::getId).containsExactly(norwegianFine.getId());
        assertThat(fines.findByCountryAndPlate("SE", "AB1234", PageRequest.of(0, 10)).getContent())
                .extracting(Fine::getId).containsExactly(swedishFine.getId());
    }

    @Test
    void aCountryThatIsNotTwoUpperCaseLettersIsRefusedByTheDatabase() {
        for (String bad : List.of("no", "NOR", "N", "1A", "")) {
            assertThatThrownBy(() -> jdbc.update(
                    "insert into fines (id, plate, country, site_id, zone_id, reason, amount, currency) values (?, 'ABC123', ?, 'z1', 'z1', 'overstay', 450, 'SEK')",
                    UUID.randomUUID(), bad))
                    .as("country '%s'", bad)
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fines_country_check");
        }
        assertThatThrownBy(() -> jdbc.update(
                "insert into fines (id, plate, country, site_id, zone_id, reason, amount, currency) values (?, 'ABC123', null, 'z1', 'z1', 'overstay', 450, 'SEK')",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aRowWrittenWithoutACountryIsSwedish() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into fines (id, plate, site_id, zone_id, reason, amount, currency) values (?, 'ABC123', 'z1', 'z1', 'overstay', 450, 'SEK')", id);

        assertThat(jdbc.queryForObject("select country from fines where id = ?", String.class, id)).isEqualTo("SE");
    }

    @Test
    void fineReasonIsStoredLowercaseAndAmountWithTwoDecimals() {
        Violation v = due("FINE11");
        Fine fine = tx.execute(s -> fines.save(Fine.issue(v, new BigDecimal("700"), "SEK", UUID.randomUUID(), NOW)));

        assertThat(jdbc.queryForObject("select reason from fines where id = ?", String.class, fine.getId()))
                .isEqualTo("wrong_permit");
        assertThat(jdbc.queryForObject("select amount from fines where id = ?", BigDecimal.class, fine.getId()))
                .isEqualByComparingTo("700.00");

        Fine loaded = fines.findById(fine.getId()).orElseThrow();
        assertThat(loaded.getReason()).isEqualTo(ViolationType.WRONG_PERMIT);
        assertThat(loaded.isPaid()).isFalse();
    }

    @Test
    void recentlyFinedLookupIgnoresOldAndResolvedRows() {
        Violation recent = due("FRESH1");
        Violation old = due("OLD111");
        markFinedInDatabase(recent.getId(), old.getId());
        jdbc.update("update spot_violations set last_seen_at = ? where id = ?",
                java.sql.Timestamp.from(NOW.minus(Duration.ofHours(1))), old.getId());

        assertThat(violations.findRecentlyFinedIds("SE", "FRESH1", spot, ViolationType.WRONG_PERMIT,
                SEEN_SINCE.minus(Duration.ofDays(3650)), PageRequest.of(0, 1))).containsExactly(recent.getId());
        assertThat(violations.findRecentlyFinedIds("SE", "OLD111", spot, ViolationType.WRONG_PERMIT,
                SEEN_SINCE, PageRequest.of(0, 1))).isEmpty();
    }

    @Test
    void zoneAndPlateListsArePagedAndOrdered() {
        open("PAGE01", UUID.randomUUID(), ViolationType.WRONG_PERMIT, NOW.minusSeconds(300), NOW.plusSeconds(600));
        Violation newest = open("PAGE01", UUID.randomUUID(), ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        open("PAGE02", UUID.randomUUID(), ViolationType.WRONG_PERMIT, NOW.minusSeconds(100), NOW.plusSeconds(600));
        Violation resolved = open("PAGE03", UUID.randomUUID(), ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        jdbc.update("update spot_violations set resolved_at = now() where id = ?", resolved.getId());
        Sort newestFirst = Sort.by(Sort.Direction.DESC, "detectedAt");

        var zonePage = violations.findActiveByZone("z1", PageRequest.of(0, 2, newestFirst));
        assertThat(zonePage.getTotalElements()).isEqualTo(3);
        assertThat(zonePage.getContent()).hasSize(2);
        assertThat(zonePage.getContent().get(0).getId()).isEqualTo(newest.getId());

        var platePage = violations.findByCountryAndPlate("SE", "PAGE01", PageRequest.of(0, 10, newestFirst));
        assertThat(platePage.getTotalElements()).isEqualTo(2);
        assertThat(platePage.getContent().get(0).getId()).isEqualTo(newest.getId());
    }

    @Test
    void staleLookupFindsOnlyActiveViolationsNotSeenSince() {
        Violation stale = open("STALE2", spot, ViolationType.WRONG_PERMIT, NOW.minus(Duration.ofHours(1)), NOW);
        open("FRESH2", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));

        List<Violation> found = violations.findStale(SEEN_SINCE, PageRequest.of(0, 10));

        assertThat(found).extracting(Violation::getId).containsExactly(stale.getId());
    }

    @Test
    void activeByPlateAndZoneListsOpenViolationsOfThatZoneOnly() {
        Violation mine = open("ZONE01", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        violations.saveAndFlush(Violation.open(UUID.randomUUID(), "z2", "z2", "ZONE01", null, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600)));

        assertThat(violations.findActiveByPlateAndZone("SE", "ZONE01", "z1")).extracting(Violation::getId).containsExactly(mine.getId());
    }


    private static final Instant FRESH_SINCE = NOW.minus(Duration.ofSeconds(120));

    @Test
    void aCarThatLeftDuringTheGraceIsNotDueEvenThoughItsGraceHasPassed() {
        // last confirmed 4 min before the grace ended, now 1 min after it: 5 min ago, older than the 120 s freshness window
        Instant graceUntil = NOW.minusSeconds(60);
        Violation gone = open("GONE11", spot, ViolationType.WRONG_PERMIT, graceUntil.minus(Duration.ofMinutes(30)), graceUntil);
        jdbc.update("update spot_violations set last_seen_at = ? where id = ?",
                java.sql.Timestamp.from(graceUntil.minus(Duration.ofMinutes(4))), gone.getId());
        Violation there = open("THERE1", spot, ViolationType.NO_PARKING, graceUntil.minus(Duration.ofMinutes(30)), graceUntil);
        jdbc.update("update spot_violations set last_seen_at = ? where id = ?",
                java.sql.Timestamp.from(NOW.minusSeconds(30)), there.getId());

        assertThat(violations.findDueForFine(NOW, FRESH_SINCE, PageRequest.of(0, 10))).containsExactly(there.getId());
        assertThat(tx.<Optional<Violation>>execute(s -> violations.claimDue(gone.getId(), NOW, FRESH_SINCE))).isEmpty();
        assertThat(tx.<Optional<Violation>>execute(s -> violations.claimDue(there.getId(), NOW, FRESH_SINCE))).isPresent();
        // the stale sweep still keeps it open (15 min window) until the car is known to be gone
        assertThat(violations.findStale(SEEN_SINCE, PageRequest.of(0, 10))).isEmpty();
    }

    @Test
    void plateListInZonesNeverContainsViolationsOfOtherZones() {
        Violation mine = open("SCOPE1", spot, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600));
        violations.saveAndFlush(Violation.open(UUID.randomUUID(), "z2", "z2", "SCOPE1", null, ViolationType.WRONG_PERMIT, NOW, NOW.plusSeconds(600)));
        violations.saveAndFlush(Violation.open(UUID.randomUUID(), "z3", "z3", "SCOPE1", null, ViolationType.OVERSTAY, NOW, NOW.plusSeconds(600)));
        Sort newestFirst = Sort.by(Sort.Direction.DESC, "detectedAt");

        assertThat(violations.findByCountryAndPlateAndZoneIdIn("SE", "SCOPE1", List.of("z1"), PageRequest.of(0, 10, newestFirst)).getContent())
                .extracting(Violation::getId).containsExactly(mine.getId());
        assertThat(violations.findByCountryAndPlateAndZoneIdIn("SE", "SCOPE1", List.of("z4"), PageRequest.of(0, 10, newestFirst)).getContent()).isEmpty();
        assertThat(violations.findByCountryAndPlateAndZoneIdIn("SE", "SCOPE1", List.of("z1", "z2"), PageRequest.of(0, 10, newestFirst)).getTotalElements())
                .isEqualTo(2);
    }
}
