package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.yhs.livestreaming.broadcast.BroadcastMemberStatusRaceIntegrationTest.LockHook;
import com.yhs.livestreaming.broadcast.app.BroadcastErrorCode;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * BC-T073(실제 PostgreSQL): 생성의 공유 잠금 대기 초과는 409·저장 0건이고, 잠금 계약에서 나온 원래 예외는 55P03의
 * {@link CannotAcquireLockException}이다(BC-D069 (1)). 짧은 상한(500ms)이 필요해 정상 대기 경쟁 테스트
 * ({@link BroadcastMemberStatusRaceIntegrationTest}, 테스트 전용 30s)와 컨텍스트를 나눴다. 잠금 호출 기록은 그 클래스의 대역을 쓴다.
 */
@SpringBootTest(properties = "member.admin.lock-timeout=500ms")
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(BroadcastMemberStatusRaceIntegrationTest.HookConfig.class)
class BroadcastCreateLockTimeoutIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordHasher hasher;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private StringRedisTemplate redis;

    @BeforeEach
    void reset() {
        LockHook.reset();
    }

    @AfterEach
    void clean() {
        LockHook.reset();
        redis.delete(redis.keys("auth:*"));
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @Test
    void createLockTimeoutIsAConflictWithoutSaving() throws Exception {
        long me = activeMember("tester01", "USER");
        String csrf = RealCsrf.issue(mockMvc);

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement st = holder.createStatement()) {
                st.execute("SELECT id FROM members WHERE id = " + me + " FOR UPDATE");
            }

            mockMvc.perform(post("/api/v1/broadcasts").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"방송\",\"expectedMemberId\":" + me + "}")
                            .with(member(me)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value(BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT.code()));
            holder.rollback();
        }

        assertThat(broadcastCount()).isZero();
        assertThat(LockHook.lastFailure.get()).as("잠금 계약에서 나온 원래 예외")
                .isExactlyInstanceOf(CannotAcquireLockException.class)
                .satisfies(e -> assertThat(sqlStateOf(e)).isEqualTo("55P03"));
    }

    private long activeMember(String username, String role) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, ?, ?, true, '닉', ?, 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, hasher.hash(PASSWORD),
                username + "@example.com", role);
    }

    private int broadcastCount() {
        return jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class);
    }

    private static String sqlStateOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
