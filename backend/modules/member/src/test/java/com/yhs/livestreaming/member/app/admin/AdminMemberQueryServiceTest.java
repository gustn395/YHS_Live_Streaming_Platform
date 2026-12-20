package com.yhs.livestreaming.member.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** MB-T084·MB-T085: 관리자 조회의 입력 검증·정규화·페이지 계산(MB-D036 ③⑤). 실제 SQL은 AdminMemberSearchPersistenceTest. */
class AdminMemberQueryServiceTest {

    private final FakeQueries members = new FakeQueries();
    private final AdminMemberQueryService service = new AdminMemberQueryService(members);

    private static Member google(long id) {
        Member member = Member.registerGoogle("g" + id + "@example.com", "구글닉");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "createdAt", Instant.parse("2026-11-01T00:00:00Z"));
        ReflectionTestUtils.setField(member, "updatedAt", Instant.parse("2026-11-02T00:00:00Z"));
        return member;
    }

    private static void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }

    @Test
    void defaultsToTheFirstPageOfTwentyAndNoFilters() { // MB-T084
        service.search(new AdminMemberSearch(null, null, null, null, null, null, null));

        assertThat(members.lastCriteria).isEqualTo(new AdminMemberCriteria(0, 20, null, null, null, null, null));
    }

    @Test
    void passesFiltersAndNormalizedPrefixes() { // MB-T084: MB-D008 정규화만(앞뒤 공백 제거·소문자)
        service.search(new AdminMemberSearch(2, 100, AccountStatus.DISABLED, MemberRole.ADMIN, AccountType.LOCAL,
                "  Ab_C ", " User%@Example.COM "));

        assertThat(members.lastCriteria).isEqualTo(new AdminMemberCriteria(2, 100, AccountStatus.DISABLED,
                MemberRole.ADMIN, AccountType.LOCAL, "ab_c", "user%@example.com"));
    }

    @Test
    void blankSearchTermsMeanNoCondition() { // 빈 검색어는 조건이 아니다
        service.search(new AdminMemberSearch(null, null, null, null, null, "   ", ""));

        assertThat(members.lastCriteria.usernamePrefix()).isNull();
        assertThat(members.lastCriteria.emailPrefix()).isNull();
    }

    @Test
    void pagingErrorUsesTheCommonPageArgsDetail() { // RF-02 F02: global PageArgs로 모아 다른 목록과 같은 문구(곱 한도 포함)
        assertThatThrownBy(() -> service.search(new AdminMemberSearch(null, 101, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("페이지 번호는 0 이상, 크기는 1~100이고 번호×크기는 2147483647 이하여야 합니다.");
    }

    @Test
    void rejectsOutOfRangePagingAndSearchTerms() { // MB-T084
        assertInvalid(() -> service.search(new AdminMemberSearch(-1, null, null, null, null, null, null)));
        assertInvalid(() -> service.search(new AdminMemberSearch(null, 0, null, null, null, null, null)));
        assertInvalid(() -> service.search(new AdminMemberSearch(null, 101, null, null, null, null, null)));
        assertInvalid(() -> service.search(new AdminMemberSearch(Integer.MAX_VALUE / 100 + 1, 100, null, null, null,
                null, null))); // page×size가 int 범위를 넘음
        assertInvalid(() -> service.search(new AdminMemberSearch(null, null, null, null, null, " a ", null)));
        assertInvalid(() -> service.search(new AdminMemberSearch(null, null, null, null, null, null, "b")));
        assertInvalid(() -> service.search(new AdminMemberSearch(null, null, null, null, null, "a".repeat(21), null)));
        assertInvalid(() -> service.search(new AdminMemberSearch(null, null, null, null, null, null,
                "e".repeat(256))));
        assertThat(members.lastCriteria).isNull();
    }

    @Test
    void acceptsTheBoundaryLengths() { // MB-T084
        service.search(new AdminMemberSearch(Integer.MAX_VALUE / 100, 100, null, null, null, "a".repeat(20),
                "e".repeat(255)));

        assertThat(members.lastCriteria.usernamePrefix()).hasSize(20);
        assertThat(members.lastCriteria.emailPrefix()).hasSize(255);
    }

    @Test
    void computesTotalsAndMapsMembers() { // MB-T084·MB-T085
        members.result = new AdminMemberQueryRepository.Result(List.of(google(9)), 41);

        AdminMemberPage page = service.search(new AdminMemberSearch(1, 20, null, null, null, null, null));

        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.totalElements()).isEqualTo(41);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.items()).singleElement().satisfies(view -> {
            assertThat(view.memberId()).isEqualTo(9);
            assertThat(view.accountType()).isEqualTo(AccountType.GOOGLE);
            assertThat(view.username()).isNull();
            assertThat(view.email()).isEqualTo("g9@example.com");
        });
    }

    @Test
    void emptyResultHasZeroPages() { // MB-T084
        members.result = new AdminMemberQueryRepository.Result(List.of(), 0);

        assertThat(service.search(new AdminMemberSearch(null, null, null, null, null, null, null)).totalPages())
                .isZero();
    }

    @Test
    void getsOneMemberOrNotFound() { // MB-T085
        members.byId = google(3);

        assertThat(service.get(3).memberId()).isEqualTo(3);
        assertThatThrownBy(() -> service.get(4)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(MemberErrorCode.MEMBER_NOT_FOUND));
    }

    static final class FakeQueries implements AdminMemberQueryRepository {

        AdminMemberCriteria lastCriteria;
        Result result = new Result(new ArrayList<>(), 0);
        Member byId;

        @Override
        public Optional<Member> findById(long id) {
            return byId != null && byId.getId() == id ? Optional.of(byId) : Optional.empty();
        }

        @Override
        public Result search(AdminMemberCriteria criteria) {
            lastCriteria = criteria;
            return result;
        }
    }
}
