package com.parkview.ruleengine.service.fine;

import com.parkview.platform.web.ResourceNotFoundException;
import com.parkview.platform.web.TooManyRequestsException;
import com.parkview.ruleengine.RecordingOutboxSink;
import com.parkview.ruleengine.config.PublicLookupProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The count of wrong plates on the public fine page against real Postgres (review F14): calls for one fine number that arrive together are
 * decided one after the other under an advisory lock, so no more than {@code max-failures} wrong plates are let through in a window, and a
 * number that is being decided does not hold up the others.
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.datasource.password=unused-overridden-by-service-connection",
        "parkview.security.issuer=http://localhost:1/auth/v1",
        "spring.kafka.listener.auto-startup=false"})
class PublicFineLookupConcurrencyTest {

    /** No broker: the sink of the outbox relay is a list, as in {@code RuleServiceFlowTest}, so no Kafka producer is created. */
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

    private static final String LOCK_PREFIX = "rule.public-fine-lookup:";

    @Autowired
    PublicFineService service;
    @Autowired
    PublicLookupProperties properties;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transaction;

    private int rows(UUID fineId, String outcome) {
        Integer n = jdbc.queryForObject("select count(*) from fine_public_lookups where fine_id = ? and outcome = ?", Integer.class, fineId, outcome);
        return n == null ? 0 : n;
    }

    @Test
    void callsThatArriveTogetherLetThroughNoMoreWrongPlatesThanTheLimit() throws Exception {
        UUID fineId = UUID.randomUUID();   // a number that does not exist counts like any other
        int calls = 30;
        ExecutorService pool = Executors.newFixedThreadPool(calls);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        service.lookup(fineId, "SE", "ABC123", "203.0.113.7");
                        return "found";
                    } catch (ResourceNotFoundException e) {
                        return "notFound";
                    } catch (TooManyRequestsException e) {
                        return "locked";
                    }
                }));
            }
            go.countDown();
            List<String> answers = new ArrayList<>();
            for (Future<String> result : results) {
                answers.add(result.get(60, TimeUnit.SECONDS));
            }

            assertThat(answers.stream().filter("notFound"::equals).count()).as("wrong plates let through").isEqualTo(properties.maxFailures());
            assertThat(answers.stream().filter("locked"::equals).count()).isEqualTo(calls - properties.maxFailures());
            assertThat(rows(fineId, "not_found")).isEqualTo(properties.maxFailures());
            assertThat(rows(fineId, "locked")).isEqualTo(calls - properties.maxFailures());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aNumberThatIsBeingDecidedHoldsUpOnlyItself() throws Exception {
        UUID busy = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            // another transaction holds the lock of `busy`, as a call that is being decided would
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
                jdbc.queryForObject("select cast(pg_advisory_xact_lock(hashtextextended(?, 0)) as text)", String.class, LOCK_PREFIX + busy);
                held.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();

            Future<?> waiting = pool.submit(() -> service.lookup(busy, "SE", "ABC123", null));
            assertThatThrownBy(() -> service.lookup(other, "SE", "ABC123", null)).as("another number is decided at once")
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> waiting.get(700, TimeUnit.MILLISECONDS)).as("the number with the lock waits").isInstanceOf(TimeoutException.class);

            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
            assertThatThrownBy(() -> waiting.get(30, TimeUnit.SECONDS)).hasCauseInstanceOf(ResourceNotFoundException.class);
            assertThat(rows(busy, "not_found")).isEqualTo(1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
