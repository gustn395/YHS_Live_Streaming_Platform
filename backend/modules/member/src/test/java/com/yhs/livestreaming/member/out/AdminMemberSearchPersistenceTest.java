package com.yhs.livestreaming.member.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.app.admin.AdminMemberCriteria;
import com.yhs.livestreaming.member.app.admin.AdminMemberQueryRepository.Result;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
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
 * MB-T084(실제 PostgreSQL): 관리자 목록 검색(MB-D036 ③). 조건 AND, status·role·accountType 정확 일치, username·email 접두 일치와
 * LIKE 와일드카드·이스케이프 문자 이스케이프, memberId 내림차순 고정, offset 페이지와 전체 건수.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({AdminMemberQueryRepositoryAdapter.class, MemberRepositoryAdapter.class, GlobalJpaConfig.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class AdminMemberSearchPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private AdminMemberQueryRepositoryAdapter adapter;

    @Autowired
    private MemberRepositoryAdapter members;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM members");
    }

    private long local(String username, String email, MemberRole role, AccountStatus status) {
        long id = members.save(Member.registerLocal(username, "hash", email, "닉네임")).getId();
        jdbc.update("UPDATE members SET role = ?, account_status = ? WHERE id = ?", role.name(), status.name(), id);
        return id;
    }

    private long google(String email) {
        long id = members.save(Member.registerGoogle(email, "구글닉")).getId();
        jdbc.update("UPDATE members SET account_status = 'ACTIVE' WHERE id = ?", id);
        return id;
    }

    private static AdminMemberCriteria all(int page, int size) {
        return new AdminMemberCriteria(page, size, null, null, null, null, null);
    }

    @Test
    void ordersByMemberIdDescendingAndPagesWithTotals() { // MB-T084
        long a = local("alpha01", "a@example.com", MemberRole.USER, AccountStatus.ACTIVE);
        long b = local("bravo01", "b@example.com", MemberRole.USER, AccountStatus.ACTIVE);
        long c = local("charlie1", "c@example.com", MemberRole.USER, AccountStatus.ACTIVE);

        Result first = adapter.search(all(0, 2));
        Result second = adapter.search(all(1, 2));

        assertThat(first.members()).extracting(Member::getId).containsExactly(c, b);
        assertThat(second.members()).extracting(Member::getId).containsExactly(a);
        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(second.totalElements()).isEqualTo(3);
    }

    @Test
    void exactFiltersAreCombinedWithAnd() { // MB-T084
        long activeAdmin = local("admin01", "admin@example.com", MemberRole.ADMIN, AccountStatus.ACTIVE);
        local("admin02", "admin2@example.com", MemberRole.ADMIN, AccountStatus.DISABLED);
        local("user0001", "user@example.com", MemberRole.USER, AccountStatus.ACTIVE);
        long googleMember = google("g@example.com");

        assertThat(adapter.search(new AdminMemberCriteria(0, 20, AccountStatus.ACTIVE, MemberRole.ADMIN, null, null,
                null)).members()).extracting(Member::getId).containsExactly(activeAdmin);
        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, AccountType.GOOGLE, null, null))
                .members()).extracting(Member::getId).containsExactly(googleMember);
        assertThat(adapter.search(new AdminMemberCriteria(0, 20, AccountStatus.ACTIVE, MemberRole.ADMIN,
                AccountType.GOOGLE, null, null)).totalElements()).isZero();
    }

    @Test
    void usernameAndEmailMatchByPrefixOnly() { // MB-T084
        long kim = local("kim01", "kim@example.com", MemberRole.USER, AccountStatus.ACTIVE);
        local("akim01", "x.kim@example.com", MemberRole.USER, AccountStatus.ACTIVE);

        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, "ki", null)).members())
                .extracting(Member::getId).containsExactly(kim);
        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, null, "kim@")).members())
                .extracting(Member::getId).containsExactly(kim);
        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, "ki", "x.")).totalElements())
                .isZero();
    }

    @Test
    void wildcardAndEscapeCharactersAreMatchedLiterally() { // MB-T084: % _ \ 이스케이프
        long underscore = local("a_b01", "pct%sign@example.com", MemberRole.USER, AccountStatus.ACTIVE);
        local("axb01", "pctxsign@example.com", MemberRole.USER, AccountStatus.ACTIVE);
        long backslash = google("back\\slash@example.com");
        google("backxslash@example.com");

        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, "a_", null)).members())
                .extracting(Member::getId).containsExactly(underscore);
        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, null, "pct%")).members())
                .extracting(Member::getId).containsExactly(underscore);
        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, null, "back\\")).members())
                .extracting(Member::getId).containsExactly(backslash);
    }

    @Test
    void googleMembersWithoutUsernameAreNotMatchedByUsername() { // MB-T084·MB-T085
        google("gg@example.com");

        assertThat(adapter.search(new AdminMemberCriteria(0, 20, null, null, null, "gg", null)).totalElements())
                .isZero();
    }

    @Test
    void findsOneMemberById() { // MB-T085
        long id = google("one@example.com");

        assertThat(adapter.findById(id)).get().extracting(Member::getUsername).isNull();
        assertThat(adapter.findById(id + 1000)).isEmpty();
    }
}
