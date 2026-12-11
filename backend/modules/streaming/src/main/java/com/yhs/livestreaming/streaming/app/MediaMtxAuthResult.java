package com.yhs.livestreaming.streaming.app;

/** MediaMTX 외부 HTTP 인증 판정 결과(ST-D019·ST-D020·ST-D021). {@link #ALLOWED} 밖은 모두 거부이고 이름은 사유(로그·테스트용)다. */
public enum MediaMtxAuthResult {
    ALLOWED,
    /** publish·read·api 밖의 action. */
    DENIED_ACTION,
    /** 자격증명 없음·형식 오류·없는 해시·이미 사용(세션이 PREPARING 아님). */
    DENIED_CREDENTIAL,
    /** 자격증명 만료(ST-D013). */
    DENIED_EXPIRED,
    /** 요청 경로가 그 방송의 {@code live/<streamPathId>}가 아님. */
    DENIED_PATH,
    /** 방송이 없거나 송출 허용(ALLOWED)·READY가 아님. */
    DENIED_BROADCAST,
    /** 세션 {@code id}가 정규 UUID 표기가 아님. */
    DENIED_CONNECTION_ID,
    /** 1회 사용 전이가 다른 전이와 경쟁해 짐(낙관적 잠금). */
    DENIED_CONFLICT,
    /** read: 경로 형식 오류이거나 방송이 LIVE·INTERRUPTED가 아님. */
    DENIED_READ,
    /** api: Control API 비밀·사용자 이름·허용 IP 불일치. */
    DENIED_API;

    public boolean allowed() {
        return this == ALLOWED;
    }
}
