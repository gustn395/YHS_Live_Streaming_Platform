package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.MemberRole;

/**
 * 검증·정규화를 마친 목록 조건(MB-D036 ③). username·email 접두어는 MB-D008 정규화(앞뒤 공백 제거·소문자)만 한 값이고, LIKE
 * 이스케이프는 저장소 어댑터가 한다. 정렬은 memberId 내림차순 고정이다. 모든 조건은 AND다.
 */
public record AdminMemberCriteria(int page, int size, AccountStatus status, MemberRole role, AccountType accountType,
                                  String usernamePrefix, String emailPrefix) {

    @Override
    public String toString() {
        return "AdminMemberCriteria[page=" + page + ", size=" + size + ", status=" + status + ", role=" + role
                + ", accountType=" + accountType + "]";
    }
}
