package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.OAuthAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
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
 * MB-T111(실제 PostgreSQL): 탈퇴 익명화와 연결 행 삭제(MB-D045 ③), 재가입(⑥). Flyway 스키마(CHECK 제약)에서 확인한다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({WithdrawalRepositoryAdapter.class, MemberRepositoryAdapter.class, GlobalJpaConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class WithdrawalPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(3);
    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");

    @Autowired
    private WithdrawalRepositoryAdapter withdrawals;

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private OAuthAccountJpaRepository links;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM member_oauth_accounts");
        jdbc.update("DELETE FROM members");
    }

    private long activeLocal(String username, String email) {
        long id = members.save(Member.registerLocal(username, "hash", email, "닉네임")).getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE', email_verified = true WHERE id = ?", id);
        return id;
    }

    private long activeGoogle(String sub, String email) {
        long id = members.save(Member.registerGoogle(email, "구글닉")).getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE', email_verified = true WHERE id = ?", id);
        links.saveAndFlush(OAuthAccount.google(id, sub, email));
        return id;
    }

    private int withdraw(long id) {
        return withdrawals.withWithdrawalLock(id, LOCK_TIMEOUT, locked -> {
            withdrawals.deleteLinks(id);
            return withdrawals.anonymize(id, NOW);
        });
    }

    @Test
    void localWithdrawalAnonymizesPersonalDataAndKeepsTheRow() { // MB-T111
        long id = activeLocal("kim01", "kim@example.com");

        assertThat(withdraw(id)).isEqualTo(1);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM members WHERE id = ?", id);
        assertThat(row.get("account_status")).isEqualTo("WITHDRAWN");
        assertThat(row.get("username")).isNull();
        assertThat(row.get("password_hash")).isNull();
        assertThat(row.get("email")).isEqualTo("withdrawn-" + id + "@withdrawn.invalid");
        assertThat(row.get("nickname")).isEqualTo("탈퇴한 회원");
        assertThat(row.get("email_verified")).isEqualTo(false);
        assertThat(row.get("account_type")).isEqualTo("LOCAL");
    }

    @Test
    void googleWithdrawalDeletesTheOAuthLink() { // MB-T111
        long id = activeGoogle("sub-1", "g@example.com");

        assertThat(withdraw(id)).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM member_oauth_accounts WHERE member_id = ?", Long.class, id))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, id))
                .isEqualTo("WITHDRAWN");
    }

    @Test
    void onlyActiveMembersAreAnonymized() { // MB-T111: 정지·PENDING은 바꾸지 않는다
        long disabled = activeLocal("lee01", "lee@example.com");
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", disabled);
        long pending = members.save(Member.registerLocal("park01", "hash", "park@example.com", "닉")).getId();

        assertThat(withdraw(disabled)).isZero();
        assertThat(withdraw(pending)).isZero();
        assertThat(jdbc.queryForObject("SELECT username FROM members WHERE id = ?", String.class, disabled))
                .isEqualTo("lee01");
    }

    @Test
    void theSameEmailAndUsernameCanSignUpAgainAfterWithdrawal() { // MB-T111, MB-D045 ⑥
        long id = activeLocal("kim01", "kim@example.com");
        withdraw(id);

        long again = members.save(Member.registerLocal("kim01", "hash", "kim@example.com", "닉네임")).getId();

        assertThat(again).isNotEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT account_status FROM members WHERE id = ?", String.class, again))
                .isEqualTo(AccountStatus.PENDING.name());
    }

    @Test
    void lockedWorkSeesTheCurrentRowAndCountsOtherActiveAdmins() { // MB-D045 ① 마지막 ADMIN 판단 재료
        long admin = activeLocal("admin01", "a@example.com");
        long other = activeLocal("admin02", "b@example.com");
        jdbc.update("UPDATE members SET role = 'ADMIN' WHERE id IN (?, ?)", admin, other);

        long others = withdrawals.withWithdrawalLock(admin, LOCK_TIMEOUT, locked -> {
            assertThat(locked).hasValueSatisfying(m -> assertThat(m.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE));
            return withdrawals.countActiveAdminsExcept(admin);
        });

        assertThat(others).isEqualTo(1);
        assertThat(withdrawals.<Boolean>withWithdrawalLock(999_999L, LOCK_TIMEOUT, locked -> locked.isEmpty())).isTrue();
    }
}
