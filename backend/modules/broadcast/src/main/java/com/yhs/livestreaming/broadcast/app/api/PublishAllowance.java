package com.yhs.livestreaming.broadcast.app.api;

/** 송출 허용 조회 결과(BC-D055). {@link #ALLOWED}가 아니면 거부 사유다. 사용자 안내 문구는 Streaming이 정한다. */
public enum PublishAllowance {
    ALLOWED,
    /** 방송이 없거나 삭제됐다. */
    NOT_FOUND,
    /** 요청자가 소유자가 아니다(상태는 드러내지 않는다). */
    NOT_OWNER,
    /** 요청자가 활성(ACTIVE) 회원이 아니다. */
    MEMBER_INACTIVE,
    /** 이미 송출 중(LIVE)이다. 새 송출을 허용하지 않는다(순서 역전 예방). */
    ALREADY_LIVE,
    /** 종료된 방송이다. */
    ENDED,
    /** 재연결 마감이 지났다({@code now >= reconnectDeadlineAt}). */
    RECONNECT_DEADLINE_PASSED
}
