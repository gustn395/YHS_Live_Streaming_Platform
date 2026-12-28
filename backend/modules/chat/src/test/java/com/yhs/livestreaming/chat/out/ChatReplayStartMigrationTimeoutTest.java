package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T061 (4): 시작 위치 인덱스 마이그레이션의 대기 상한(CH-D082 (11)). 운영과 같은 Flyway 기본값(group=false, 마이그레이션마다 트랜잭션)으로 실제
 * SQL 파일을 실행한다. 경과 시간은 단언하지 않는다. 생성 시간 초과(statement_timeout)는 자동화하지 않는다(regression-log 5.3절의 실측으로 정한 값).
 */
@Testcontainers
class ChatReplayStartMigrationTimeoutTest {

    private static final String PREVIOUS_VERSION = "20261227.2";
    private static final String VERSION = "20261227.4";
    /** 대상 버전의 바로 앞과 뒤. */
    private static final String JUST_BEFORE = "20261227.3.1";
    private static final String JUST_AFTER = "20261227.4.1";
    private static final String INDEX = "ix_chat_messages_replay_start";
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    /** 대기 상한이 없을 때 테스트가 멈추지 않게 하는 안전장치다. 상한 값을 검증하지 않는다. */
    private static final Duration HANG_GUARD = Duration.ofSeconds(60);

    /** 테스트마다 이전 버전의 빈 DB에서 시작해야 해서 static이 아니다. */
    @Container
    PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void migrateToThePreviousVersion() {
        dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        flyway().target(PREVIOUS_VERSION).load().migrate();
    }

    @Test
    void 저장이_끝나지_않으면_인덱스와_이력을_남기지_않고_실패하며_끝난_뒤_다시_실행하면_적용된다() throws SQLException {
        try (Connection writer = dataSource.getConnection(); Statement statement = writer.createStatement()) {
            writer.setAutoCommit(false);
            statement.executeUpdate("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                    + "created_at) VALUES (1, 1, gen_random_uuid(), 'TEXT', '메시지', now())");

            Throwable failure = assertTimeoutPreemptively(HANG_GUARD,
                    () -> catchThrowable(() -> flyway().target(VERSION).load().migrate()));

            assertThat(sqlStates(failure)).contains(LOCK_NOT_AVAILABLE);
            assertThat(indexCount()).isZero();
            assertThat(historyOf(VERSION)).isEmpty();
            writer.rollback();
        }

        flyway().target(VERSION).load().migrate();

        assertThat(indexCount()).isOne();
        assertThat(historyOf(VERSION)).containsExactly(true);
    }

    @Test
    void 대기_상한은_이_마이그레이션_트랜잭션에만_적용되고_같은_세션의_이전_값으로_돌아온다() {
        SettingsProbe before = new SettingsProbe(JUST_BEFORE);
        SettingsProbe after = new SettingsProbe(JUST_AFTER);

        flyway().initSql("SET lock_timeout = '1234ms'; SET statement_timeout = '45678ms'")
                .javaMigrations(before, after).target(after.version).load().migrate();

        assertThat(historyOf(VERSION)).containsExactly(true);
        assertThat(before.settings.lockTimeout()).isEqualTo("1234ms");
        assertThat(before.settings.statementTimeout()).isEqualTo("45678ms");
        assertThat(after.settings).as("같은 백엔드 PID와 변경 전 설정").isEqualTo(before.settings);
    }

    private FluentConfiguration flyway() {
        return Flyway.configure().dataSource(dataSource);
    }

    private long indexCount() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_class WHERE relname = ?", Long.class, INDEX);
    }

    private List<Boolean> historyOf(String version) {
        return jdbc.queryForList("SELECT success FROM flyway_schema_history WHERE version = ?", Boolean.class, version);
    }

    private static List<String> sqlStates(Throwable failure) {
        List<String> states = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                states.add(sql.getSQLState());
            }
        }
        return states;
    }

    private record SessionSettings(int backendPid, String lockTimeout, String statementTimeout) {
    }

    /** 대상 마이그레이션의 바로 앞과 뒤에 끼워, Flyway가 쓰는 그 DB 세션의 설정을 읽는다. */
    private static final class SettingsProbe implements JavaMigration {

        private final MigrationVersion version;
        private SessionSettings settings;

        private SettingsProbe(String version) {
            this.version = MigrationVersion.fromVersion(version);
        }

        @Override
        public void migrate(Context context) throws SQLException {
            try (Statement statement = context.getConnection().createStatement();
                 ResultSet row = statement.executeQuery("SELECT pg_backend_pid(), current_setting('lock_timeout'), "
                         + "current_setting('statement_timeout')")) {
                row.next();
                settings = new SessionSettings(row.getInt(1), row.getString(2), row.getString(3));
            }
        }

        @Override
        public MigrationVersion getVersion() {
            return version;
        }

        @Override
        public String getDescription() {
            return "settings probe";
        }

        @Override
        public Integer getChecksum() {
            return null;
        }

        @Override
        public boolean canExecuteInTransaction() {
            return true;
        }
    }
}
