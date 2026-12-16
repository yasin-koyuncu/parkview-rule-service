package com.parkview.ruleengine.persistence;

import com.parkview.ruleengine.readmodel.SessionView;
import com.parkview.ruleengine.readmodel.SessionViewRepository;
import com.parkview.ruleengine.repository.SessionLimitNoticeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The claims of the notice before the longest stay and the query that finds the parkings to look at (ADR 0036), against Postgres. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SessionLimitNoticeRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withInitScript("test-schema.sql");

    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
    private static final UUID NOBODY = new UUID(0, 0);

    @Autowired
    SessionLimitNoticeRepository notices;
    @Autowired
    SessionViewRepository sessions;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("delete from session_limit_notices");
        jdbc.update("delete from sessions.sessions");
        jdbc.update("delete from identity.user_plates");
        jdbc.update("insert into identity.user_plates (user_id, plate, country) values (?, 'ABC123', 'SE'), (?, 'XYZ789', 'SE')", UUID.randomUUID(), UUID.randomUUID());
    }

    private UUID park(String plate, String startedAt, String endedAt, String voidedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into sessions.sessions (id, plate, zone_id, started_at, ended_at, voided_at) values (?, ?, 'z1', ?::timestamptz, ?::timestamptz, ?::timestamptz)",
                id, plate, startedAt, endedAt, voidedAt);
        return id;
    }

    private List<UUID> unannounced() {
        return sessions.findUnannounced(Instant.EPOCH, NOBODY, PageRequest.of(0, 50)).stream().map(SessionView::getId).toList();
    }

    @Test
    void claimsASessionOnceOnly() {
        UUID id = UUID.randomUUID();

        assertThat(notices.claim(id, NOW)).isEqualTo(1);
        assertThat(notices.claim(id, NOW.plusSeconds(60))).as("the second claim, from another instance or sweep, gets nothing").isZero();

        assertThat(jdbc.queryForObject("select count(*) from session_limit_notices where session_id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select sent_at from session_limit_notices where session_id = ?", java.sql.Timestamp.class, id).toInstant())
                .as("the first claim's time is kept").isEqualTo(NOW);
    }

    @Test
    void findsTheRunningParkingsOfRegisteredPlatesInOrderOfStart() {
        UUID later = park("XYZ789", "2026-12-16T09:00:00Z", null, null);
        UUID earlier = park("ABC123", "2026-12-16T08:00:00Z", null, null);

        assertThat(unannounced()).containsExactly(earlier, later);
    }

    @Test
    void doesNotFindAnEndedAVoidedOrAnUnregisteredParking() {
        park("ABC123", "2026-12-16T08:00:00Z", "2026-12-16T08:30:00Z", null);
        park("ABC123", "2026-12-16T08:10:00Z", null, "2026-12-16T08:20:00Z");
        park("NOONE1", "2026-12-16T08:20:00Z", null, null);

        assertThat(unannounced()).isEmpty();
    }

    @Test
    void doesNotFindAParkingWhoseNoticeHasBeenClaimed() {
        UUID claimed = park("ABC123", "2026-12-16T08:00:00Z", null, null);
        UUID open = park("XYZ789", "2026-12-16T09:00:00Z", null, null);
        notices.claim(claimed, NOW);

        assertThat(unannounced()).containsExactly(open);
    }

    @Test
    void walksPageByPageWithTheKeyOfTheLastOne() {
        UUID a = park("ABC123", "2026-12-16T08:00:00Z", null, null);
        UUID b = park("XYZ789", "2026-12-16T08:00:00Z", null, null);
        UUID c = park("ABC123", "2026-12-16T09:00:00Z", null, null);
        List<SessionView> firstPage = sessions.findUnannounced(Instant.EPOCH, NOBODY, PageRequest.of(0, 2));
        assertThat(firstPage).hasSize(2);

        SessionView last = firstPage.get(1);
        List<UUID> rest = sessions.findUnannounced(last.getStartedAt(), last.getId(), PageRequest.of(0, 2)).stream().map(SessionView::getId).toList();

        assertThat(firstPage.stream().map(SessionView::getId).toList()).as("two at the same start are ordered by id").containsExactlyInAnyOrder(a, b)
                .doesNotContain(c);
        assertThat(rest).containsExactly(c);
    }

    @Test
    void purgesOnlyTheOldClaims() {
        UUID old = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        notices.claim(old, NOW.minusSeconds(20L * 86400));
        notices.claim(recent, NOW.minusSeconds(86400));

        assertThat(notices.purgeOlderThan(NOW.minusSeconds(14L * 86400))).isEqualTo(1);

        assertThat(jdbc.queryForList("select session_id from session_limit_notices", UUID.class)).containsExactly(recent);
    }
}
