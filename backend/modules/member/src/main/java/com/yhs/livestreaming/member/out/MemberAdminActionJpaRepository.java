package com.yhs.livestreaming.member.out;

import com.yhs.livestreaming.member.domain.MemberAdminAction;
import org.springframework.data.jpa.repository.JpaRepository;

/** 감사 이력 저장(MB-D037 ⑤). 조회·수정·삭제 API는 두지 않는다. */
interface MemberAdminActionJpaRepository extends JpaRepository<MemberAdminAction, Long> {
}
