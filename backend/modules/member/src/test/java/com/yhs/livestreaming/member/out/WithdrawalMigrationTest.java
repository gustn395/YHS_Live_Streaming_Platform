package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * MB-T113(실제 PostgreSQL): 탈퇴 마이그레이션 {@code V20261130_1}은 제약만 넓히고 기존 행을 바꾸지 않는다(MB-D045 ⑦). 바로 앞
 * 버전까지 적용한 DB에 {@code withdrawn.invalid} 이메일 회원을 넣고 마이그레이션한 뒤 그 행이 그대로인지 본다.
 */
@Testcontainers
class WithdrawalMigrationTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void migrationKeepsExistingRowsIncludingReservedDomainEmails() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("20261129.2").load()
                .migrate();
        jdbc.update("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                + "account_status, created_at, updated_at) VALUES ('legacy01', 'hash', 'withdrawn-1@withdrawn.invalid', "
                + "true, '기존', 'USER', 'LOCAL', 'ACTIVE', now(), now())");
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM members WHERE username = 'legacy01'");

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

        assertThat(jdbc.queryForMap("SELECT * FROM members WHERE username = 'legacy01'")).isEqualTo(before);
        // 넓어진 제약: WITHDRAWN만 username·password_hash 없이 LOCAL일 수 있다
        jdbc.update("UPDATE members SET account_status = 'WITHDRAWN', username = NULL, password_hash = NULL "
                + "WHERE email = 'withdrawn-1@withdrawn.invalid'");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO members (username, password_hash, email, email_verified, "
                + "nickname, role, account_type, account_status, created_at, updated_at) VALUES (NULL, NULL, "
                + "'x@example.com', false, '닉', 'USER', 'LOCAL', 'ACTIVE', now(), now())"))
                .hasMessageContaining("ck_members_local_credentials");
    }
}
