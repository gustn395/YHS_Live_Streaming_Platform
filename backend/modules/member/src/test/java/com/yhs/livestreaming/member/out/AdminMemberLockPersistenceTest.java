package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.admin.AdminMemberChangeService;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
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
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * MB-T091·MB-T092·MB-T093·MB-T094(실제 PostgreSQL): 관리자 변경 직렬화(MB-D037). advisory lock과 lock_timeout이 같은 트랜잭션·
 * 연결에 걸리는지, 잠금 대기 초과가 Redis 전 409가 되는지, 동시 상호 정지·강등이 ADMIN 0명을 만들지 않는지, 대기 중 강등된 요청자가
 * 잠금 뒤 다시 읽혀 403이 되는지(영속성 컨텍스트가 이전 값을 돌려주지 않는지), Redis 실패면 회원·감사 이력이 롤백되는지 본다.
 * 순서는 래치·배리어로 고정하고 Thread.sleep은 쓰지 않는다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({AdminMemberChangeRepositoryAdapter.class, MemberRepositoryAdapter.class, GlobalJpaConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class AdminMemberLockPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Duration SHORT = Duration.ofMillis(300);
    private static final Duration LONG = Duration.ofSeconds(10);

    @Autowired
    private AdminMemberChangeRepositoryAdapter adapter;

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private JdbcTemplate jdbc;

    private final BlockingRevoker revoker = new BlockingRevoker();

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM members");
    }

    private long member(String name, MemberRole role, AccountStatus status) {
        long id = members.save(Member.registerLocal(name, "hash", name + "@example.com", "닉네임")).getId();
        jdbc.update("UPDATE members SET role = ?, account_status = ? WHERE id = ?", role.name(), status.name(), id);
        return id;
    }

    private AdminMemberChangeService service(Duration lockTimeout) {
        return new AdminMemberChangeService(adapter, revoker, lockTimeout, Clock.systemUTC());
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, id);
    }

    private long activeAdmins() {
        return jdbc.queryForObject("SELECT count(*) FROM members WHERE role = 'ADMIN' AND account_status = 'ACTIVE'",
                Long.class);
    }

    private long auditRows() {
        return jdbc.queryForObject("SELECT count(*) FROM member_admin_actions", Long.class);
    }

    private static Object codeOf(Throwable thrown) {
        Throwable cause = thrown instanceof java.util.concurrent.ExecutionException ? thrown.getCause() : thrown;
        assertThat(cause).isInstanceOf(BusinessException.class);
        return ((BusinessException) cause).errorCode();
    }

    @Test
    void lockTimeoutAndAdvisoryLockApplyToTheSameTransactionAndConnection() { // MB-D037 ①: 같은 트랜잭션·연결
        long admin = member("admin01", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long target = member("user0001", MemberRole.USER, AccountStatus.ACTIVE);

        Map<String, Object> seen = adapter.withAdminChangeLock(admin, target, Duration.ofMillis(1234), locked ->
                jdbc.queryForMap("SELECT current_setting('lock_timeout') AS timeout, (SELECT count(*) FROM pg_locks "
                        + "WHERE locktype = 'advisory' AND pid = pg_backend_pid() AND granted) AS advisory, "
                        + "(SELECT count(*) FROM pg_locks l JOIN pg_class c ON c.oid = l.relation WHERE c.relname = "
                        + "'members' AND l.mode = 'RowShareLock' AND l.pid = pg_backend_pid()) AS rowlock"));

        assertThat(seen.get("timeout")).isEqualTo("1234ms");
        assertThat(seen.get("advisory")).isEqualTo(1L);
        assertThat(seen.get("rowlock")).isEqualTo(1L);
        // 트랜잭션이 끝나면 설정·잠금이 풀린다(SET LOCAL, 트랜잭션 단위 advisory lock)
        assertThat(jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class)).isEqualTo("0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory'", Long.class))
                .isZero();
    }

    @Test
    void waitingLongerThanTheLockTimeoutForTheAdvisoryLockIsAConflictBeforeRedis() throws Exception { // MB-T093
        long admin = member("admin01", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long target = member("user0001", MemberRole.USER, AccountStatus.ACTIVE);
        long other = member("user0002", MemberRole.USER, AccountStatus.ACTIVE);
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Object> holder = pool.submit(() -> adapter.withAdminChangeLock(admin, other, LONG, locked -> {
                holding.countDown();
                await(release);
                return null;
            }));
            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> adapter.withAdminChangeLock(admin, target, SHORT, locked -> null))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            assertThat(codeOf(catchThrown(() -> service(SHORT).changeStatus(admin, target, AccountStatus.DISABLED,
                    "사유")))).isEqualTo(MemberErrorCode.ADMIN_CHANGE_CONFLICT);

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(revoker.calls).isEmpty();
        assertThat(statusOf(target)).isEqualTo("ACTIVE");
        assertThat(auditRows()).isZero();
    }

    @Test
    void waitingLongerThanTheLockTimeoutForAMemberRowLockIsAConflict() throws Exception { // MB-T093: 회원 행 잠금
        long admin = member("admin01", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long target = member("user0001", MemberRole.USER, AccountStatus.ACTIVE);
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // 로그인 완료·비밀번호 변경처럼 회원 행 하나만 잠그는 트랜잭션(MB-D035)
            Future<Object> holder = pool.submit(() -> members.withLockedMember(target, found -> {
                holding.countDown();
                await(release);
                return null;
            }));
            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(codeOf(catchThrown(() -> service(SHORT).changeStatus(admin, target, AccountStatus.DISABLED,
                    "사유")))).isEqualTo(MemberErrorCode.ADMIN_CHANGE_CONFLICT);

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(revoker.calls).isEmpty();
        assertThat(statusOf(target)).isEqualTo("ACTIVE");
    }

    @Test
    void concurrentMutualDisablingNeverLeavesZeroActiveAdmins() throws Exception { // MB-T091
        for (int round = 0; round < 5; round++) {
            clean();
            long a = member("admina" + round, MemberRole.ADMIN, AccountStatus.ACTIVE);
            long b = member("adminb" + round, MemberRole.ADMIN, AccountStatus.ACTIVE);
            List<Throwable> failures = runTogether(
                    () -> service(LONG).changeStatus(a, b, AccountStatus.DISABLED, "상호 정지"),
                    () -> service(LONG).changeStatus(b, a, AccountStatus.DISABLED, "상호 정지"));

            assertThat(activeAdmins()).isEqualTo(1);
            assertThat(failures).hasSize(1);
            assertThat(codeOf(failures.get(0))).isEqualTo(CommonErrorCode.ACCESS_DENIED);
            assertThat(auditRows()).isEqualTo(1);
        }
    }

    @Test
    void concurrentMutualDemotionNeverLeavesZeroActiveAdmins() throws Exception { // MB-T091
        for (int round = 0; round < 5; round++) {
            clean();
            long a = member("admina" + round, MemberRole.ADMIN, AccountStatus.ACTIVE);
            long b = member("adminb" + round, MemberRole.ADMIN, AccountStatus.ACTIVE);
            List<Throwable> failures = runTogether(
                    () -> service(LONG).changeRole(a, b, MemberRole.USER, "상호 강등"),
                    () -> service(LONG).changeRole(b, a, MemberRole.USER, "상호 강등"));

            assertThat(activeAdmins()).isEqualTo(1);
            assertThat(failures).hasSize(1);
            assertThat(codeOf(failures.get(0))).isEqualTo(CommonErrorCode.ACCESS_DENIED);
        }
    }

    @Test
    void aRequesterDemotedWhileWaitingIsReadAgainAfterTheLockAndDenied() throws Exception { // MB-T092
        long demoter = member("admin01", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long waiter = member("admin02", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long target = member("user0001", MemberRole.USER, AccountStatus.ACTIVE);
        revoker.blockNext();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 1) demoter가 waiter를 강등: UPDATE·감사 이력 뒤 Redis 단계에서 잠금을 쥔 채 멈춘다
            Future<Object> demotion = pool.submit(() ->
                    service(LONG).changeRole(demoter, waiter, MemberRole.USER, "강등"));
            assertThat(revoker.entered.await(10, TimeUnit.SECONDS)).isTrue();

            // 2) waiter는 강등 전에 인가를 통과한 요청으로 대상을 정지하려 한다: advisory lock에서 기다린다
            Future<Object> stale = pool.submit(() ->
                    service(LONG).changeStatus(waiter, target, AccountStatus.DISABLED, "정지"));
            assertThatThrownBy(() -> stale.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

            // 3) 강등이 커밋되면 waiter의 요청은 잠금 뒤 다시 읽은 역할(USER)로 거부된다
            revoker.release.countDown();
            demotion.get(10, TimeUnit.SECONDS);
            assertThat(codeOf(catchThrown(() -> stale.get(10, TimeUnit.SECONDS))))
                    .isEqualTo(CommonErrorCode.ACCESS_DENIED);
        } finally {
            revoker.release.countDown();
            pool.shutdownNow();
        }
        assertThat(statusOf(target)).isEqualTo("ACTIVE");
        assertThat(auditRows()).isEqualTo(1);
    }

    @Test
    void redisFailureRollsBackTheMemberChangeAndTheAudit() { // MB-T094
        long admin = member("admin01", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long target = member("user0001", MemberRole.USER, AccountStatus.ACTIVE);
        revoker.failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service(LONG).changeStatus(admin, target, AccountStatus.DISABLED, "사유"))
                .isSameAs(revoker.failure);

        assertThat(statusOf(target)).isEqualTo("ACTIVE");
        assertThat(auditRows()).isZero();
        assertThat(revoker.calls).containsExactly(target + ":DISABLE");
    }

    @Test
    void successfulChangeCommitsTheMemberAndTheAuditRow() { // MB-T086
        long admin = member("admin01", MemberRole.ADMIN, AccountStatus.ACTIVE);
        long target = member("user0001", MemberRole.USER, AccountStatus.ACTIVE);

        var view = service(LONG).changeStatus(admin, target, AccountStatus.DISABLED, "운영 정책 위반");

        assertThat(view.accountStatus()).isEqualTo(AccountStatus.DISABLED);
        assertThat(statusOf(target)).isEqualTo("DISABLED");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM member_admin_actions");
        assertThat(row).containsEntry("target_member_id", target).containsEntry("actor_member_id", admin)
                .containsEntry("action", "STATUS_CHANGE").containsEntry("before_value", "ACTIVE")
                .containsEntry("after_value", "DISABLED").containsEntry("reason", "운영 정책 위반");
        assertThat(row.get("created_at")).isNotNull();
        assertThat(revoker.calls).containsExactly(target + ":DISABLE");
    }

    @SafeVarargs
    private List<Throwable> runTogether(java.util.concurrent.Callable<Object>... tasks) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(tasks.length);
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        List<Throwable> failures = new ArrayList<>();
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (var task : tasks) {
                futures.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            for (Future<Object> future : futures) {
                try {
                    future.get(20, TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException ex) {
                    failures.add(ex.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return failures;
    }

    private static Throwable catchThrown(ThrowingRunnable action) {
        try {
            action.run();
        } catch (Throwable thrown) {
            return thrown;
        }
        throw new AssertionError("예외가 나지 않았다");
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("래치 대기 시간 초과");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** Redis 대역: 호출을 기록하고, 요청하면 한 번 멈추거나(잠금을 쥔 채) 실패한다. */
    static final class BlockingRevoker implements MemberAuthStateRevoker {

        final List<String> calls = java.util.Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean block;
        volatile RuntimeException failure;

        void blockNext() {
            block = true;
        }

        @Override
        public void revoke(long memberId, Scope scope) {
            calls.add(memberId + ":" + scope);
            if (block) {
                block = false;
                entered.countDown();
                await(release);
            }
            if (failure != null) {
                throw failure;
            }
        }
    }
}
