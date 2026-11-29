package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.MemberRole;

/**
 * 관리자 회원 목록 요청(MB-D036 ③). 값은 입력 그대로이고 정규화·검증은 {@link AdminMemberQueryService}가 한다. null인 조건은 쓰지
 * 않는다. 이메일·검색어가 들어 있으므로 로그에 남기지 않는다({@code toString}에서 검색어를 뺀다).
 */
public record AdminMemberSearch(Integer page, Integer size, AccountStatus status, MemberRole role,
                                AccountType accountType, String username, String email) {

    @Override
    public String toString() {
        return "AdminMemberSearch[page=" + page + ", size=" + size + ", status=" + status + ", role=" + role
                + ", accountType=" + accountType + "]";
    }
}
