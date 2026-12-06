package com.yhs.livestreaming.member.app.api;

import java.util.Optional;

/**
 * 다른 모듈용 회원 상태 공유 잠금 공개 인터페이스(MB-D049). 다른 모듈이 회원 상태에 따라 쓰기를 판정할 때 탈퇴(MB-D045)·정지
 * (MB-D037)와 순서를 맞추려고 쓴다. 일반 조회는 {@link MemberQueryApi}를 쓴다(잠금 없음).
 * <p>호출자의 쓰기 트랜잭션 안에서만 부른다(없으면 {@link org.springframework.transaction.IllegalTransactionStateException}).
 * 잠금은 호출자 트랜잭션이 커밋·롤백할 때까지 유지된다. 잠금 실패는 원래 예외 그대로 나오며 그 트랜잭션은 롤백해야 한다.
 * 잠금 대기 시간 초과는 {@link org.springframework.dao.CannotAcquireLockException}(가장 깊은 원인 SQLState 55P03)이고, 같은 타입에
 * 교착(40P01)·직렬화 실패(40001)도 올 수 있으므로 구분이 필요하면 호출자가 SQLState로 고른다.
 */
public interface MemberStatusLockApi {

    /** 회원 행을 공유 잠금으로 잡고 현재 상태를 돌려준다. 회원이 없으면 비어 있다. */
    Optional<MemberAccountStatus> lockStatusForShare(long memberId);
}
