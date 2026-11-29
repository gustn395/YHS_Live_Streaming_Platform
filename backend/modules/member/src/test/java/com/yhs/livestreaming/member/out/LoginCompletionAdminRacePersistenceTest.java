package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.global.security.jwt.IssuedAccessToken;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.admin.AdminMemberChangeService;
import com.yhs.livestreaming.member.app.login.LoginCompletionService;
import com.yhs.livestreaming.member.app.otp.VerifiedOtp;
import com.yhs.livestreaming.member.app.password.CredentialFingerprint;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.session.RefreshRotation;
import com.yhs.livestreaming.member.app.session.RefreshTokenRecord;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * MB-T097·MB-T086(실제 PostgreSQL): 로그인 완료(LOCAL·GOOGLE)와 관리자 정지·역할 변경의 양방향 경합(MB-D040 ①, MB-D037). 두 쪽이
 * 같은 회원 행 잠금으로 직렬화되므로, 로그인 완료가 먼저면 그 세션은 뒤의 관리자 변경이 폐기하고, 관리자 변경이 먼저면 로그인
 * 완료가 잠금 뒤 다시 읽은 상태·역할을 쓴다. 순서는 래치로 고정하고, 상대 쪽이 기다리는지는 Future 시간 제한으로 본다. 세션
 * 저장소는 메모리 대역(실제 Lua는 Redis 테스트가 확인)이다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({AdminMemberChangeRepositoryAdapter.class, MemberRepositoryAdapter.class, GoogleAccountRepositoryAdapter.class,
        GlobalJpaConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class LoginCompletionAdminRacePersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Duration LONG = Duration.ofSeconds(10);

    @Autowired
    private AdminMemberChangeRepositoryAdapter adminRepository;

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private GoogleAccountRepositoryAdapter googleAccounts;

    @Autowired
    private JdbcTemplate jdbc;

    private final Sessions sessions = new Sessions();
    private final Map<String, String> issuedRoles = new ConcurrentHashMap<>();

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM member_admin_actions");
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
    }

    private LoginCompletionService completion() {
        return new LoginCompletionService(members, sessions, (memberId, role, sessionId, expiresAt) -> {
            issuedRoles.put(sessionId, role);
            return new IssuedAccessToken("jwt", expiresAt);
        }, Clock.systemUTC(), googleAccounts);
    }

    private AdminMemberChangeService admin() {
        return new AdminMemberChangeService(adminRepository, sessions, LONG, Clock.systemUTC());
    }

    private long adminMember() {
        long id = members.save(Member.registerLocal("admin01", "hash", "admin01@example.com", "관리자")).getId();
        jdbc.update("UPDATE members SET role = 'ADMIN', account_status = 'ACTIVE' WHERE id = ?", id);
        return id;
    }

    private long localMember() {
        long id = members.save(Member.registerLocal("tester01", "hash-l", "tester01@example.com", "닉네임")).getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE' WHERE id = ?", id);
        return id;
    }

    private long googleMember() {
        long id = googleAccounts.create(Member.registerGoogle("g@example.com", "구글"), "sub-1", "g@example.com").getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE', email_verified = true WHERE id = ?", id);
        return id;
    }

    private static VerifiedOtp verified(long memberId, boolean google) {
        return google ? new VerifiedOtp(memberId, "g@example.com", null)
                : new VerifiedOtp(memberId, "tester01@example.com", CredentialFingerprint.of("hash-l"));
    }

    @Test
    void googleCompletionFirstThenDisablingRevokesTheNewSession() throws Exception { // MB-T097: 완료 먼저
        completionFirstThenAdmin(googleMember(), true, false);
    }

    @Test
    void localCompletionFirstThenDisablingRevokesTheNewSession() throws Exception { // LOCAL 로그인과 정지: 완료 먼저
        completionFirstThenAdmin(localMember(), false, false);
    }

    @Test
    void googleCompletionFirstThenRoleChangeRevokesTheNewSession() throws Exception { // MB-T097: 완료 먼저(역할)
        completionFirstThenAdmin(googleMember(), true, true);
    }

    @Test
    void disablingFirstMakesTheWaitingGoogleCompletionFail() throws Exception { // MB-T097: 정지 먼저
        adminFirstThenCompletion(googleMember(), true, false);
    }

    @Test
    void disablingFirstMakesTheWaitingLocalCompletionFail() throws Exception { // LOCAL 로그인과 정지: 정지 먼저
        adminFirstThenCompletion(localMember(), false, false);
    }

    @Test
    void roleChangeFirstMakesTheWaitingGoogleCompletionUseTheNewRole() throws Exception { // MB-T097: 역할 먼저
        adminFirstThenCompletion(googleMember(), true, true);
    }

    private void completionFirstThenAdmin(long target, boolean google, boolean roleChange) throws Exception {
        long admin = adminMember();
        sessions.blockNextCreate();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> login = pool.submit(() -> completion().complete(verified(target, google)));
            assertThat(sessions.createEntered.await(10, TimeUnit.SECONDS)).isTrue(); // 완료가 회원 행 잠금을 쥔 채 저장 중

            Future<?> change = pool.submit(() -> roleChange
                    ? admin().changeRole(admin, target, MemberRole.ADMIN, "승격")
                    : admin().changeStatus(admin, target, AccountStatus.DISABLED, "정지"));
            assertThatThrownBy(() -> change.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

            sessions.releaseCreate.countDown();
            login.get(10, TimeUnit.SECONDS);
            change.get(10, TimeUnit.SECONDS);
        } finally {
            sessions.releaseCreate.countDown();
            pool.shutdownNow();
        }
        assertThat(sessions.created).hasSize(1);
        assertThat(sessions.liveFor(target)).isEmpty(); // 먼저 만든 세션은 뒤의 관리자 변경이 폐기했다
    }

    private void adminFirstThenCompletion(long target, boolean google, boolean roleChange) throws Exception {
        long admin = adminMember();
        sessions.blockNextRevoke();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<?> login;
        try {
            Future<?> change = pool.submit(() -> roleChange
                    ? admin().changeRole(admin, target, MemberRole.ADMIN, "승격")
                    : admin().changeStatus(admin, target, AccountStatus.DISABLED, "정지"));
            assertThat(sessions.revokeEntered.await(10, TimeUnit.SECONDS)).isTrue(); // 변경이 잠금을 쥔 채 Redis 단계

            login = pool.submit(() -> completion().complete(verified(target, google)));
            assertThatThrownBy(() -> login.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

            sessions.releaseRevoke.countDown();
            change.get(10, TimeUnit.SECONDS);
            if (roleChange) {
                login.get(10, TimeUnit.SECONDS);
            } else {
                assertThatThrownBy(() -> login.get(10, TimeUnit.SECONDS)).cause()
                        .isInstanceOfSatisfying(BusinessException.class,
                                ex -> assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.ACCOUNT_DISABLED));
            }
        } finally {
            sessions.releaseRevoke.countDown();
            pool.shutdownNow();
        }
        if (roleChange) {
            assertThat(sessions.created).hasSize(1);
            assertThat(issuedRoles.get(sessions.created.get(0))).isEqualTo("ADMIN");
        } else {
            assertThat(sessions.created).isEmpty();
        }
    }

    /** 메모리 세션 저장소 + 정리 포트 대역. 저장·정리를 한 번 멈출 수 있다. */
    static final class Sessions implements LoginSessionStore, MemberAuthStateRevoker {

        final Map<String, Long> live = new ConcurrentHashMap<>();
        final List<String> created = new java.util.concurrent.CopyOnWriteArrayList<>();
        final CountDownLatch createEntered = new CountDownLatch(1);
        final CountDownLatch releaseCreate = new CountDownLatch(1);
        final CountDownLatch revokeEntered = new CountDownLatch(1);
        final CountDownLatch releaseRevoke = new CountDownLatch(1);
        private volatile boolean blockCreate;
        private volatile boolean blockRevoke;

        void blockNextCreate() {
            blockCreate = true;
        }

        void blockNextRevoke() {
            blockRevoke = true;
        }

        List<String> liveFor(long memberId) {
            return live.entrySet().stream().filter(e -> e.getValue() == memberId).map(Map.Entry::getKey).toList();
        }

        @Override
        public CreateResult create(NewLoginSession session) {
            if (blockCreate) {
                blockCreate = false;
                createEntered.countDown();
                await(releaseCreate);
            }
            live.put(session.sessionId(), session.memberId());
            created.add(session.sessionId());
            return CreateResult.CREATED;
        }

        @Override
        public void revoke(long memberId, Scope scope) {
            if (blockRevoke) {
                blockRevoke = false;
                revokeEntered.countDown();
                await(releaseRevoke);
            }
            if (scope != Scope.ENABLE) {
                live.values().removeIf(owner -> owner == memberId);
            }
        }

        @Override
        public Optional<RefreshTokenRecord> findRefresh(String refreshTokenHash) {
            return Optional.empty();
        }

        @Override
        public RotateResult rotate(RefreshRotation rotation) {
            return RotateResult.INVALID;
        }

        @Override
        public RevokeResult revoke(String sessionId, long memberId) {
            return live.remove(sessionId, memberId) ? RevokeResult.REVOKED : RevokeResult.NOT_FOUND;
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
    }
}
