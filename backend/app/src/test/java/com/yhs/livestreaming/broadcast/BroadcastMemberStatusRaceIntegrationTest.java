package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.yhs.livestreaming.broadcast.app.BroadcastErrorCode;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.admin.AdminMemberChangeRepository;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberStatusLockApi;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalRepository;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalService;
import com.yhs.livestreaming.member.domain.AccountStatus;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * BC-T071~BC-T074(실제 PostgreSQL): 방송 생성의 회원 행 공유 잠금(BC-D068·BC-D069, MB-D049)과 탈퇴(MB-D045 ④)·정지(MB-D037)의
 * 직렬화. 생성 쪽 멈춤은 실제 {@link MemberStatusLockApi}를 감싼 대역이 잠금을 잡은 직후에 둔다(생성 트랜잭션은 실제 서비스 그대로).
 * 탈퇴·정지 쪽 잠금 보유는 member 저장소의 실제 잠금 경로(서비스와 같은 순서)로 하고, 생성 선점 뒤 탈퇴는 실제
 * {@link WithdrawalService}로 한다. 순서는 래치와 pg_stat_activity 대기 확인으로 고정하고 Thread.sleep은 쓰지 않는다.
 */
@SpringBootTest(properties = "member.admin.lock-timeout=500ms")
@AutoConfigureMockMvc
@AppIntegrationTest
class BroadcastMemberStatusRaceIntegrationTest {

    private static final Duration LONG = Duration.ofSeconds(10);
    private static final String PASSWORD = "correct horse battery staple";

    /** 생성의 공유 잠금 직후 멈춤과, 잠금 호출에서 나온 원래 예외 기록. */
    static final class LockHook {
        static volatile CountDownLatch lockedSignal;
        static volatile CountDownLatch release;
        static final AtomicReference<RuntimeException> lastFailure = new AtomicReference<>();

        static void reset() {
            lockedSignal = null;
            release = null;
            lastFailure.set(null);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class HookConfig {
        @Bean
        static BeanPostProcessor memberStatusLockHook() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (!(bean instanceof MemberStatusLockApi real)) {
                        return bean;
                    }
                    return (MemberStatusLockApi) memberId -> {
                        Optional<MemberAccountStatus> status;
                        try {
                            status = real.lockStatusForShare(memberId);
                        } catch (RuntimeException e) {
                            LockHook.lastFailure.set(e);
                            throw e;
                        }
                        CountDownLatch signal = LockHook.lockedSignal;
                        CountDownLatch release = LockHook.release;
                        if (signal != null && release != null) {
                            LockHook.lockedSignal = null; // 한 번만 멈춘다
                            signal.countDown();
                            await(release);
                        }
                        return status;
                    };
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private BroadcastService broadcasts;

    @Autowired
    private WithdrawalRepository withdrawalLocks;

    @Autowired
    private WithdrawalService withdrawals;

    @Autowired
    private MemberQueryApi memberQueries;

    @Autowired
    private AdminMemberChangeRepository adminLocks;

    @Autowired
    private PasswordHasher hasher;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private StringRedisTemplate redis;

    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @BeforeEach
    void reset() {
        LockHook.reset();
    }

    @AfterEach
    void clean() {
        LockHook.reset();
        pool.shutdownNow();
        redis.delete(redis.keys("auth:*"));
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM members");
    }

    // ---- BC-T071: 탈퇴·정지 선점 뒤 생성 ----

    @Test
    void createWaitsForAWithdrawalHoldingTheRowAndIsDeniedAfterItCommits() throws Exception {
        long me = activeMember("tester01", "USER");
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<Object> withdrawal = pool.submit(() -> withdrawalLocks.withWithdrawalLock(me, LONG, locked -> {
            withdrawalLocks.anonymize(me, Instant.now());
            holding.countDown();
            await(release);
            return null;
        }));
        assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Object> create = pool.submit(() -> broadcasts.create(me, "방송", null));
        waitUntilALockWaits();
        // MB-T135: 실제 탈퇴 잠금이 행을 쥔 동안에도 일반 조회는 기다리지 않는다(커밋 전이라 ACTIVE)
        assertThat(assertTimeout(Duration.ofSeconds(2), () -> memberQueries.isActive(me))).isTrue();

        release.countDown();
        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(failureOf(create)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.ACCESS_DENIED));
        assertThat(broadcastCount()).isZero();
    }

    @Test
    void createWaitsForASuspensionHoldingTheRowAndIsDeniedAfterItCommits() throws Exception {
        long admin = activeMember("admin001", "ADMIN");
        long target = activeMember("tester01", "USER");
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        Future<Object> suspension = pool.submit(() -> adminLocks.withAdminChangeLock(admin, target, LONG, locked -> {
            adminLocks.updateStatus(target, AccountStatus.ACTIVE, AccountStatus.DISABLED, Instant.now());
            holding.countDown();
            await(release);
            return null;
        }));
        assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Object> create = pool.submit(() -> broadcasts.create(target, "방송", null));
        waitUntilALockWaits();

        release.countDown();
        suspension.get(10, TimeUnit.SECONDS);

        assertThat(failureOf(create)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.ACCESS_DENIED));
        assertThat(broadcastCount()).isZero();
    }

    // ---- BC-T072: 생성 선점 뒤 탈퇴 ----

    @Test
    void withdrawalWaitsForACreateHoldingTheShareLockAndSucceedsAfterIt() throws Exception {
        long me = activeMember("tester01", "USER");
        CountDownLatch locked = new CountDownLatch(1);
        LockHook.release = new CountDownLatch(1);
        LockHook.lockedSignal = locked;

        Future<Object> create = pool.submit(() -> broadcasts.create(me, "방송", null));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Object> withdrawal = pool.submit(() -> {
            withdrawals.withdraw(new AuthenticatedMember(me, "USER", "s".repeat(43)), me, PASSWORD, null);
            return null;
        });
        waitUntilALockWaits();
        assertThat(statusOf(me)).isEqualTo("ACTIVE");

        LockHook.release.countDown();
        create.get(10, TimeUnit.SECONDS);
        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(broadcastCount()).as("탈퇴 전에 만든 방송").isEqualTo(1);
        assertThat(statusOf(me)).isEqualTo("WITHDRAWN");
    }

    // ---- BC-T073: 잠금 대기 초과 ----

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
                            .content("{\"title\":\"방송\"}").with(member(me)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value(BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT.code()));
            holder.rollback();
        }

        assertThat(broadcastCount()).isZero();
        assertThat(LockHook.lastFailure.get()).as("잠금 계약에서 나온 원래 예외")
                .isExactlyInstanceOf(CannotAcquireLockException.class)
                .satisfies(e -> assertThat(sqlStateOf(e)).isEqualTo("55P03"));
    }

    // ---- BC-T074: 같은 회원 동시 생성 ----

    @Test
    void concurrentCreatesOfTheSameMemberBothSucceed() throws Exception {
        long me = activeMember("tester01", "USER");
        CountDownLatch locked = new CountDownLatch(1);
        LockHook.release = new CountDownLatch(1);
        LockHook.lockedSignal = locked;

        Future<Object> first = pool.submit(() -> broadcasts.create(me, "첫 방송", null));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        Future<Object> second = pool.submit(() -> broadcasts.create(me, "둘째 방송", null));
        second.get(10, TimeUnit.SECONDS); // 첫 생성이 공유 잠금을 쥔 동안 끝난다

        LockHook.release.countDown();
        first.get(10, TimeUnit.SECONDS);
        assertThat(broadcastCount()).isEqualTo(2);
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

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, id);
    }

    private void waitUntilALockWaits() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'",
                    Long.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("잠금 대기가 생기지 않았다");
    }

    private static Throwable failureOf(Future<?> future) throws Exception {
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("실패해야 한다");
    }

    private static String sqlStateOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
