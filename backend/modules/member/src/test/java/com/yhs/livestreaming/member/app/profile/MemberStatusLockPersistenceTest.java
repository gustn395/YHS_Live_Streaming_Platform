package com.yhs.livestreaming.member.app.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.app.admin.MemberAdminProperties;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberStatusLockApi;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.out.MemberRepositoryAdapter;
import com.yhs.livestreaming.member.out.MemberStatusLockStoreAdapter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * MB-T133~MB-T135(실제 PostgreSQL): 회원 상태 공유 잠금 공개 계약(MB-D049). 애플리케이션 연결 풀을 1개로 고정해 실패 뒤 다음
 * 트랜잭션이 같은 연결을 쓰게 하고(설정 유출 확인), 경쟁 상대는 풀 밖의 JDBC 연결로 잠금을 쥔다. Thread.sleep은 쓰지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.datasource.hikari.maximum-pool-size=1"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({MemberStatusLockService.class, MemberQueryService.class, MemberRepositoryAdapter.class,
        MemberStatusLockStoreAdapter.class, GlobalJpaConfig.class,
        MemberStatusLockPersistenceTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class MemberStatusLockPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    /** member 설정 member.admin.lock-timeout(MB-D049 ④). 테스트에서는 짧게 둔다. */
    static final Duration LOCK_TIMEOUT = Duration.ofMillis(300);

    @TestConfiguration
    static class Config {
        @Bean
        MemberAdminProperties memberAdminProperties() {
            return new MemberAdminProperties(LOCK_TIMEOUT);
        }
    }

    @Autowired
    private MemberStatusLockApi locks;

    @Autowired
    private MemberQueryService queries;

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM members");
    }

    @Test
    void outsideTransactionIsRejected() { // MB-T133
        long id = member("ACTIVE");

        assertThatThrownBy(() -> locks.lockStatusForShare(id)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void returnsTheCurrentStatusOrEmpty() { // MB-T133
        long active = member("ACTIVE");
        long withdrawn = member("WITHDRAWN");

        assertThat(inTx(() -> locks.lockStatusForShare(active))).contains(MemberAccountStatus.ACTIVE);
        assertThat(inTx(() -> locks.lockStatusForShare(withdrawn))).contains(MemberAccountStatus.WITHDRAWN);
        assertThat(inTx(() -> locks.lockStatusForShare(Long.MAX_VALUE))).isEmpty();
    }

    @Test
    void theShareLockIsHeldUntilTheCallerTransactionEnds() throws Exception { // MB-T133
        long id = member("ACTIVE");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<MemberAccountStatus>> caller = pool.submit(() -> inTx(() -> {
                Optional<MemberAccountStatus> status = locks.lockStatusForShare(id);
                locked.countDown();
                await(release);
                return status;
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(tryForUpdateNowait(id)).as("호출자 트랜잭션이 열린 동안 FOR UPDATE는 막힌다").isFalse();

            release.countDown();
            assertThat(caller.get(10, TimeUnit.SECONDS)).contains(MemberAccountStatus.ACTIVE);
            assertThat(tryForUpdateNowait(id)).as("호출자 트랜잭션이 끝나면 잠금이 풀린다").isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void restoresTheCallerLockTimeoutAfterASuccessfulLock() { // MB-T134 (1)
        long id = member("ACTIVE");

        String after = inTx(() -> {
            jdbc.queryForObject("SELECT set_config('lock_timeout', '1234ms', true)", String.class);
            locks.lockStatusForShare(id);
            return jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class);
        });

        assertThat(after).isEqualTo("1234ms");
    }

    @Test
    void failureKeepsTheOriginalExceptionAndDoesNotLeakTheSettingToTheNextTransaction() throws Exception { // MB-T134 (2)
        long id = member("ACTIVE");
        String before = jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class);

        try (Connection holder = rawConnection()) {
            holder.setAutoCommit(false);
            try (Statement st = holder.createStatement()) {
                st.execute("SELECT id FROM members WHERE id = " + id + " FOR UPDATE");
            }

            assertThatThrownBy(() -> callBounded(holder, Duration.ofSeconds(10), () -> inTx(() -> locks.lockStatusForShare(id))))
                    .isExactlyInstanceOf(CannotAcquireLockException.class)
                    .satisfies(e -> assertThat(sqlStateOf(e)).as("원래 예외(잠금 대기 초과)").isEqualTo("55P03"))
                    // 실제 원인 체인: 가장 깊은 원인만으로 SQLException·SQLState를 판별할 수 있는지(BC-D069 (1))
                    .satisfies(e -> assertThat(causeChain(e)).containsExactly(CannotAcquireLockException.class.getName(),
                            "org.hibernate.exception.LockTimeoutException", "org.postgresql.util.PSQLException"))
                    .satisfies(e -> assertThat(NestedExceptionUtils.getMostSpecificCause(e))
                            .isInstanceOfSatisfying(SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("55P03")));
            holder.rollback();
        }

        assertThat(jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class))
                .as("실패 뒤 다음 트랜잭션(같은 연결)에 설정이 남지 않는다").isEqualTo(before);
        assertThat(inTx(() -> jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class)))
                .isEqualTo(before);
    }

    @Test
    void isActiveDoesNotWaitForARowLock() throws Exception { // MB-T135 보조(외부 연결 FOR UPDATE). 실제 탈퇴 잠금 경로는 app BroadcastMemberStatusRaceIntegrationTest
        long id = member("ACTIVE");

        try (Connection holder = rawConnection()) {
            holder.setAutoCommit(false);
            try (Statement st = holder.createStatement()) {
                st.execute("SELECT id FROM members WHERE id = " + id + " FOR UPDATE");
            }

            boolean active = callBounded(holder, Duration.ofSeconds(2), () -> queries.isActive(id));

            assertThat(active).isTrue();
            holder.rollback();
        }
    }

    private long member(String status) {
        long id = members.save(Member.registerLocal("user" + System.nanoTime() % 100000000, "pw:secret",
                System.nanoTime() + "@example.com", "닉")).getId();
        jdbc.update("UPDATE members SET account_status = ? WHERE id = ?", status, id);
        return id;
    }

    private <T> T inTx(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    /**
     * 행 잠금을 기다릴 수 있는 호출을 작업 스레드에서 제한 시간 안에 실행한다. 회귀로 대기가 끝나지 않으면 멈추지 않고
     * {@link TimeoutException}으로 실패한다. 끝나면 holder를 먼저 롤백해 잠금을 풀고 작업 스레드를 끝낸다. 작업이 던진 예외는
     * {@link ExecutionException}을 풀어 원래 예외 그대로 던진다(원래 예외 단언 유지). holder는 풀 밖 연결이라 작업이 기다리는 것은
     * 풀 연결이 아니라 행 잠금이다.
     */
    private static <T> T callBounded(Connection holder, Duration limit, Callable<T> work) throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            return worker.submit(work).get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException original) {
                throw original;
            }
            throw e;
        } finally {
            holder.rollback();
            worker.shutdownNow();
        }
    }

    private static Connection rawConnection() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private static boolean tryForUpdateNowait(long id) throws SQLException {
        try (Connection c = rawConnection(); Statement st = c.createStatement()) {
            c.setAutoCommit(false);
            try {
                st.execute("SELECT id FROM members WHERE id = " + id + " FOR UPDATE NOWAIT");
                return true;
            } catch (SQLException e) {
                assertThat(e.getSQLState()).isEqualTo("55P03");
                return false;
            } finally {
                c.rollback();
            }
        }
    }

    private static List<String> causeChain(Throwable e) {
        List<String> chain = new ArrayList<>();
        for (Throwable t = e; t != null; t = t.getCause()) {
            chain.add(t.getClass().getName());
        }
        return chain;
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
