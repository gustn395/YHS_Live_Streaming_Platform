package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.recording.app.ReplayRepository;
import com.yhs.livestreaming.recording.app.ReplayRepository.Unfilled;
import com.yhs.livestreaming.recording.app.ReplayRow;
import com.yhs.livestreaming.recording.domain.StopReason;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 실제 PostgreSQL에서 공개 목록의 정렬·만료와 종료 시각 채우기 대상(RC-T029·RC-T038·RC-T081). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, ReplayRepositoryAdapter.class, ReplayPersistenceTest.Config.class})
@Testcontainers
class ReplayPersistenceTest {

    @TestConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T = Instant.parse("2026-12-01T00:00:00.123456Z");
    private static final Instant BEFORE = T.minusSeconds(100);

    @Autowired
    private ReplayRepository replays;
    @Autowired
    private JdbcTemplate jdbc;
    private ReplayFixture fixture;

    @BeforeEach
    void fixture() {
        fixture = new ReplayFixture(jdbc);
    }

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline RESTART IDENTITY "
                + "CASCADE");
    }

    private Instant endedAt(long id) {
        Timestamp value = jdbc.queryForObject("SELECT broadcast_ended_at FROM recordings WHERE id = ?",
                Timestamp.class, id);
        return value == null ? null : value.toInstant();
    }

    @Test
    void listsTheLatestEndedFirstAndTheLargerIdFirstWhenTied() {
        long older = fixture.published(1, 20, T, false);
        long tiedLow = fixture.published(2, 20, T.plusSeconds(1), false);
        long tiedHigh = fixture.published(3, 20, T.plusSeconds(1), false);

        Page<ReplayRow> first = replays.findPublished(BEFORE, 0, 2);
        Page<ReplayRow> second = replays.findPublished(BEFORE, 1, 2);

        assertThat(first).extracting(ReplayRow::recordingId).containsExactly(tiedHigh, tiedLow);
        assertThat(second).extracting(ReplayRow::recordingId).containsExactly(older);
        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(first.getTotalPages()).isEqualTo(2);
    }

    @Test
    void readsTheStoredValues() {
        long id = fixture.published(7, 20, T, true);
        assertThat(replays.findPublishedById(id, BEFORE)).contains(new ReplayRow(id, 7, 20, T, 2000,
                StopReason.DURATION_LIMIT, ReplayFixture.objectKey(7)));
    }

    /** 종료 시각이 하한과 같으면 정확히 만료된 것이다. */
    @Test
    void excludesTheRowThatExpiresExactlyNow() {
        long id = fixture.published(1, 20, T, false);

        assertThat(replays.findPublishedById(id, T)).isEmpty();
        assertThat(replays.findPublished(T, 0, 20)).isEmpty();
        assertThat(replays.findPublishedByBroadcast(1, T, 0, 20)).isEmpty();
        assertThat(replays.findPublishedById(id, T.minusNanos(1000))).isPresent();
        assertThat(replays.findPublishedById(id, T.plusNanos(999))).as("DB는 마이크로초까지만 본다").isEmpty();
    }

    @Test
    void neverReadsARecordingThatIsNotPublishedOrHasNoEndTime() {
        long unfilled = fixture.published(1, 20, null, false);
        long processed = fixture.published(2, 20, T, false);
        jdbc.update("UPDATE recordings SET status = 'PROCESSED', published_at = NULL WHERE id = ?", processed);

        assertThat(replays.findPublished(BEFORE, 0, 20)).isEmpty();
        assertThat(replays.findPublishedById(unfilled, BEFORE)).isEmpty();
        assertThat(replays.findPublishedById(processed, BEFORE)).isEmpty();
        assertThat(replays.findPublishedByBroadcast(1, BEFORE, 0, 20)).isEmpty();
    }

    /** 토큰이 다르면 무효가 된 작업의 결과다. */
    @Test
    void neverReadsTheResultOfAnotherProcessToken() {
        long current = fixture.published(1, 20, T, false);
        long stale = fixture.published(2, 20, T, false);
        jdbc.update("UPDATE recording_results SET process_token = ? WHERE recording_id = ?", ReplayFixture.token(99),
                stale);

        Page<ReplayRow> all = replays.findPublished(BEFORE, 0, 20);
        Page<ReplayRow> ofCurrent = replays.findPublishedByBroadcast(1, BEFORE, 0, 20);
        Page<ReplayRow> ofStale = replays.findPublishedByBroadcast(2, BEFORE, 0, 20);

        assertThat(all).extracting(ReplayRow::recordingId).containsExactly(current);
        assertThat(all.getTotalElements()).isEqualTo(1);
        assertThat(ofCurrent).extracting(ReplayRow::recordingId).containsExactly(current);
        assertThat(ofCurrent.getTotalElements()).isEqualTo(1);
        assertThat(ofStale).isEmpty();
        assertThat(ofStale.getTotalElements()).isZero();
        assertThat(replays.findPublishedById(current, BEFORE)).isPresent();
        assertThat(replays.findPublishedById(stale, BEFORE)).isEmpty();
    }

    @Test
    void readsOnlyTheRecordingOfTheBroadcast() {
        fixture.published(1, 20, T, false);
        long mine = fixture.published(2, 20, T, false);

        Page<ReplayRow> found = replays.findPublishedByBroadcast(2, BEFORE, 0, 20);

        assertThat(found).extracting(ReplayRow::recordingId).containsExactly(mine);
        assertThat(found.getTotalElements()).isEqualTo(1);
        assertThat(replays.findPublishedByBroadcast(2, BEFORE, 1, 20).getTotalElements())
                .as("범위를 넘은 페이지도 전체 수를 준다").isEqualTo(1);
    }

    @Test
    void readsTheTimelineInVideoOrder() {
        long id = fixture.published(1, 20, T, false);
        fixture.timeline(fixture.published(2, 20, T, false), 0, 0, 9, T);
        fixture.timeline(id, 1, 1000, 2000, T.plusSeconds(60));
        fixture.timeline(id, 0, 0, 1000, T);

        assertThat(replays.findTimeline(id)).extracting(TimelineEntry::getVideoStartMs).containsExactly(0L, 1000L);
    }

    // ---- 종료 시각 채우기 ----

    @Test
    void findsOnlyPublishedRowsWithoutAnEndTimeInsideTheRange() {
        long first = fixture.published(1, 20, null, false);
        fixture.published(2, 20, T, false);
        long third = fixture.published(3, 20, null, false);
        long processed = fixture.published(4, 20, null, false);
        jdbc.update("UPDATE recordings SET status = 'PROCESSED', published_at = NULL WHERE id = ?", processed);

        assertThat(replays.findMaxUnfilledId()).isEqualTo(third);
        assertThat(replays.countUnfilled()).isEqualTo(2);
        assertThat(replays.findUnfilled(0, third, 1)).containsExactly(new Unfilled(first, 1));
        assertThat(replays.findUnfilled(first, third, 10)).containsExactly(new Unfilled(third, 3));
        assertThat(replays.findUnfilled(0, third - 1, 10)).containsExactly(new Unfilled(first, 1));
    }

    @Test
    void hasNoMaximumWhenNothingIsUnfilled() {
        fixture.published(1, 20, T, false);
        assertThat(replays.findMaxUnfilledId()).isZero();
        assertThat(replays.countUnfilled()).isZero();
    }

    @Test
    void fillsAnEmptyEndTimeButNeverOverwritesOne() {
        long id = fixture.published(1, 20, null, false);

        assertThat(replays.fillBroadcastEndedAt(id, T)).isTrue();
        assertThat(replays.fillBroadcastEndedAt(id, T.plusSeconds(9))).isFalse();

        assertThat(endedAt(id)).isEqualTo(T);
    }
}
