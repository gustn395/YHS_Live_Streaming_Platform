package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.member.domain.Member;
import java.util.List;
import java.util.Optional;

/** 관리자 회원 조회 포트(MB-D036 ③). 구현은 out 패키지의 JPA 어댑터다(MyBatis 없음). */
public interface AdminMemberQueryRepository {

    Optional<Member> findById(long id);

    /** 조건을 AND로 묶고 memberId 내림차순으로 {@code criteria.page()}번째 페이지를 돌려준다. */
    Result search(AdminMemberCriteria criteria);

    record Result(List<Member> members, long totalElements) {
    }
}
