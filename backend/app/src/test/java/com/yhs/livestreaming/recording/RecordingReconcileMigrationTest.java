package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 대사({@code V20261230_3}), 정리 권한({@code V20261230_4}), 삭제({@code V20261230_5})를 새 DB와, 그 앞 버전까지 적용하고 데이터가 있는 DB에 적용한다. */
class RecordingReconcileMigrationTest {

    private static final String VERSION = "20261230.5";

    private static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @BeforeAll
    static void start() {
        postgres.start();
    }

    @AfterAll
    static void stop() {
        postgres.stop();
    }

    private static JdbcTemplate database(String name) {
        new JdbcTemplate(source(postgres.getDatabaseName())).execute("CREATE DATABASE " + name);
        return new JdbcTemplate(source(name));
    }

    private static DriverManagerDataSource source(String name) {
        return new DriverManagerDataSource(postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + name),
                postgres.getUsername(), postgres.getPassword());
    }

    @ParameterizedTest
    @ValueSource(strings = {"20261230.2", "20261230.3", "20261230.4"})
    void aNewDatabaseAndAnUpgradedOneEndUpTheSame(String previous) {
        String suffix = previous.replace('.', '_');
        JdbcTemplate fresh = database("fresh_" + suffix);
        Flyway.configure().dataSource(fresh.getDataSource()).load().migrate();

        JdbcTemplate upgraded = database("upgraded_" + suffix);
        Flyway.configure().dataSource(upgraded.getDataSource()).target(previous).load().migrate();
        assertThat(versions(upgraded)).contains(previous).doesNotContain(VERSION);
        ReplayFixtures data = new ReplayFixtures(upgraded);
        long owner = data.member("방송자", "ACTIVE");
        Instant ended = ReplayFixtures.NOW;
        long published = data.published(data.broadcast(owner, "공개", ended), owner, ended);
        long failed = data.recording(data.broadcast(owner, "실패", ended), owner, ReplayFixtures.processed("FAILED")
                + ", failed_stage = 'MERGE', failed_elapsed_ms = 5");
        long withheld = data.recording(data.broadcast(owner, "보류", ended), owner,
                ReplayFixtures.processed("WITHHELD") + ", hold_reason = 'LOST'");
        List<Map<String, Object>> before = existingColumns(upgraded);

        Flyway.configure().dataSource(upgraded.getDataSource()).load().migrate();

        assertThat(versions(upgraded)).isEqualTo(versions(fresh)).contains(VERSION);
        assertThat(schema(upgraded)).isEqualTo(schema(fresh)).isNotEmpty();
        assertThat(existingColumns(upgraded)).as("기존 값은 그대로다").isEqualTo(before)
                .extracting(row -> row.get("id")).containsExactly(published, failed, withheld);
        assertThat(upgraded.queryForList("SELECT DISTINCT failure_count, next_retry_at, boundary_forced, ingest_hold, "
                + "source_missing_ms, withdrawn_at FROM recordings")).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("failure_count", 0).containsEntry("next_retry_at", null)
                .containsEntry("boundary_forced", false).containsEntry("ingest_hold", null)
                .containsEntry("source_missing_ms", 0L).containsEntry("withdrawn_at", null));
        assertThat(upgraded.queryForList("SELECT local_cleaning_started_at FROM recording_results", Instant.class))
                .as("이미 공개한 결과는 아직 권한을 얻지 않았다").isNotEmpty().containsOnlyNulls();
        assertThat(upgraded.update("UPDATE recordings SET hold_reason = 'BOUNDARY_UNKNOWN' WHERE id = ?", withheld))
                .isEqualTo(1);
    }

    private static List<String> versions(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class);
    }

    private static List<Map<String, Object>> existingColumns(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT id, status, hold_reason, failed_stage, failed_elapsed_ms, published_at, "
                + "broadcast_ended_at FROM recordings ORDER BY id");
    }

    /** 열·제약·인덱스. */
    private static List<String> schema(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                SELECT 'c ' || table_name || '.' || column_name || ' ' || data_type || ' ' || is_nullable || ' '
                    || coalesce(column_default, '') FROM information_schema.columns WHERE table_schema = 'public'
                UNION ALL SELECT 'k ' || conrelid::regclass || ' ' || conname || ' ' || pg_get_constraintdef(oid)
                    FROM pg_constraint WHERE connamespace = 'public'::regnamespace
                UNION ALL SELECT 'i ' || indexdef FROM pg_indexes WHERE schemaname = 'public'
                ORDER BY 1""", String.class);
    }
}
