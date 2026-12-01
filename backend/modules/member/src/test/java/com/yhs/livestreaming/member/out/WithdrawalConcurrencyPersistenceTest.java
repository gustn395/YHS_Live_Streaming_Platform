package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.credential.PasswordChangeAttemptLimiter;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import com.yhs.livestreaming.member.app.otp.MemberOtpProperties;
import com.yhs.livestreaming.member.app.otp.OtpCodes;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.session.RefreshRotation;
import com.yhs.livestreaming.member.app.session.RefreshTokenRecord;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalService;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.OAuthAccount;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * MB-T124(실제 PostgreSQL): 탈퇴 직렬화(MB-D045 ④⑤). 관리자 둘의 동시 탈퇴가 ADMIN 0명을 만들지 않는지, 관리자 변경과 같은
 * advisory lock을 쓰는지, 로그인 완료 잠금이 탈퇴 뒤 WITHDRAWN을 보는지, GOOGLE 이메일 갱신(연결 행 → 회원 행)과 교착하지
 * 않는지 본다. 순서는 래치·배리어와 pg_stat_activity 대기 확인으로 고정하고 Thread.sleep은 쓰지 않는다. Redis는 대역이다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({WithdrawalRepositoryAdapter.class, AdminMemberChangeRepositoryAdapter.class, MemberRepositoryAdapter.class,
        GlobalJpaConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class WithdrawalConcurrencyPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Duration SHORT = Duration.ofMillis(300);
    private static final Duration LONG = Duration.ofSeconds(10);
    private static final String OTP_KEY = "Zm9vYmFyZm9vYmFyZm9vYmFyZm9vYmFyZm9vYmFyMTI=";

    @Autowired
    private WithdrawalRepositoryAdapter withdrawals;

    @Autowired
    private AdminMemberChangeRepositoryAdapter adminChanges;

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private OAuthAccountJpaRepository links;

    @Autowired
    private MemberJpaRepository memberJpa;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<String> revoked = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
        revoked.clear();
    }

    @Test
    void concurrentWithdrawalOfTheLastTwoAdminsLeavesOneAdmin() throws Exception { // MB-T124 ①
        for (int round = 0; round < 5; round++) {
            clean();
            long a = activeLocal("admina" + round, "ADMIN");
            long b = activeLocal("adminb" + round, "ADMIN");

            List<Throwable> failures = runTogether(() -> withdraw(a), () -> withdraw(b));

            assertThat(failures).singleElement().satisfies(failure ->
                    assertThat(((BusinessException) failure).errorCode()).isEqualTo(MemberErrorCode.LAST_ADMIN_PROTECTED));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM members WHERE role = 'ADMIN' "
                    + "AND account_status = 'ACTIVE'", Long.class)).isEqualTo(1L);
        }
    }

    @Test
    void withdrawalWaitsForTheSameAdvisoryLockAsAdminChanges() throws Exception { // MB-T124 ②
        long admin = activeLocal("admin01", "ADMIN");
        long me = activeLocal("user0001", "USER");
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Object> holder = pool.submit(() -> adminChanges.withAdminChangeLock(admin, admin, LONG, locked -> {
                holding.countDown();
                await(release);
                return null;
            }));
            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(codeOf(() -> service(SHORT).withdraw(user(me), me, "secret", null)))
                    .isEqualTo(MemberErrorCode.ADMIN_CHANGE_CONFLICT);
            assertThat(statusOf(me)).isEqualTo("ACTIVE");

            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        withdraw(me);
        assertThat(statusOf(me)).isEqualTo("WITHDRAWN");
    }

    @Test
    void aLoginCompletionWaitingOnTheRowSeesTheWithdrawal() throws Exception { // MB-T124 ③(MB-D045 ⑤)
        long me = activeLocal("user0001", "USER");
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> withdrawal = pool.submit(() -> withdrawals.withWithdrawalLock(me, LONG, locked -> {
                withdrawals.anonymize(me, Instant.now());
                holding.countDown();
                await(release);
                return null;
            }));
            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
            // 로그인 완료처럼 회원 행 하나만 잠그는 트랜잭션(MB-D035 ③·MB-D040)은 탈퇴 커밋을 기다린 뒤 최신 값을 읽는다
            Future<AccountStatus> completion = pool.submit(() -> members.withLockedMember(me,
                    found -> found.map(Member::getAccountStatus).orElse(null)));
            waitUntilALockWaits();

            release.countDown();
            withdrawal.get(10, TimeUnit.SECONDS);
            assertThat(completion.get(10, TimeUnit.SECONDS)).isEqualTo(AccountStatus.WITHDRAWN);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void withdrawalDoesNotDeadlockWithAGoogleEmailUpdate() throws Exception { // MB-T124 ④(MB-D045 ④ 잠금 순서)
        long me = activeGoogle("sub-1", "g@example.com");
        CountDownLatch linkUpdated = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // GoogleAccountRepositoryAdapter.updateActiveEmail과 같은 순서: 연결 행 UPDATE → 회원 행 UPDATE
            Future<Integer> emailUpdate = pool.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                links.updateEmail(me, OAuthAccount.GOOGLE, "new@example.com");
                linkUpdated.countDown();
                await(release);
                return memberJpa.updateEmailOfActive(me, "new@example.com", Instant.now(),
                        com.yhs.livestreaming.member.domain.AccountType.GOOGLE, AccountStatus.ACTIVE);
            }));
            assertThat(linkUpdated.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Object> withdrawal = pool.submit(() -> {
                withdrawGoogle(me);
                return null;
            });
            waitUntilALockWaits(); // 탈퇴가 연결 행 잠금에서 기다린다(회원 행은 아직 잡지 않음)

            release.countDown();
            assertThat(emailUpdate.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            withdrawal.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(statusOf(me)).isEqualTo("WITHDRAWN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM member_oauth_accounts", Long.class)).isZero();
    }

    // ----- 도우미 -----

    private long activeLocal(String username, String role) {
        long id = members.save(Member.registerLocal(username, "pw:secret", username + "@example.com", "닉")).getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE', role = ? WHERE id = ?", role, id);
        return id;
    }

    private long activeGoogle(String sub, String email) {
        long id = members.save(Member.registerGoogle(email, "구글")).getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE', email_verified = true WHERE id = ?", id);
        links.saveAndFlush(OAuthAccount.google(id, sub, email));
        return id;
    }

    private Object withdraw(long id) {
        service(LONG).withdraw(user(id), id, "secret", null);
        return null;
    }

    /** GOOGLE은 OTP 검증을 거치므로 저장소 잠금 흐름만 서비스와 같은 순서로 실행한다. */
    private void withdrawGoogle(long id) {
        withdrawals.withWithdrawalLock(id, LONG, locked -> {
            assertThat(locked).hasValueSatisfying(m -> assertThat(m.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE));
            withdrawals.deleteLinks(id);
            return withdrawals.anonymize(id, Instant.now());
        });
    }

    private static AuthenticatedMember user(long id) {
        return new AuthenticatedMember(id, "USER", "sid-" + id);
    }

    private WithdrawalService service(Duration lockTimeout) {
        PasswordHasher hasher = new PasswordHasher() {
            @Override
            public String hash(String rawPassword) {
                return "pw:" + rawPassword;
            }

            @Override
            public boolean matches(String rawPassword, String storedHash) {
                return storedHash.equals("pw:" + rawPassword);
            }

            @Override
            public boolean needsRehash(String storedHash) {
                return false;
            }
        };
        PasswordChangeAttemptLimiter attempts = new PasswordChangeAttemptLimiter() {
            @Override
            public Optional<Duration> blockedFor(long memberId) {
                return Optional.empty();
            }

            @Override
            public FailureOutcome recordFailure(long memberId) {
                return new FailureOutcome(false, Duration.ZERO);
            }

            @Override
            public void recordSuccess(long memberId) {
            }
        };
        return new WithdrawalService(members, new NoSessions(), withdrawals, null,
                new OtpCodes(new MemberOtpProperties(OTP_KEY, "k1")), (email, code, at) -> {
                }, hasher, attempts, (memberId, scope) -> revoked.add(memberId + ":" + scope), lockTimeout,
                Clock.systemUTC());
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, id);
    }

    /** 다른 연결이 행·advisory 잠금을 기다리는 상태가 될 때까지 기다린다. */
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

    private static Object codeOf(Runnable action) {
        try {
            action.run();
        } catch (BusinessException ex) {
            return ex.errorCode();
        }
        throw new AssertionError("예외가 나지 않았다");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("해제 신호가 오지 않았다");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    @SafeVarargs
    private List<Throwable> runTogether(Callable<Object>... tasks) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(tasks.length);
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        List<Throwable> failures = new ArrayList<>();
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            for (Future<Object> future : futures) {
                try {
                    future.get(20, TimeUnit.SECONDS);
                } catch (ExecutionException ex) {
                    failures.add(ex.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return failures;
    }

    /** 탈퇴 전 상태 확인에서 세션 폐기가 필요 없는 경로만 쓰므로 호출되면 실패한다. */
    private static final class NoSessions implements LoginSessionStore {
        @Override
        public CreateResult create(NewLoginSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RefreshTokenRecord> findRefresh(String refreshTokenHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RotateResult rotate(RefreshRotation rotation) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RevokeResult revoke(String sessionId, long memberId) {
            throw new UnsupportedOperationException();
        }
    }
}
