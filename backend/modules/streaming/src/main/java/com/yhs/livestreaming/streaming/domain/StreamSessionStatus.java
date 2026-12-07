package com.yhs.livestreaming.streaming.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * 송출 세션 상태(ST-D011). 방송 상태(broadcast)와 따로 관리한다. CLOSED·FAILED는 끝난 상태이고, 나머지 넷이 유효 세션이다(ST-D012).
 * DB의 상태 CHECK와 부분 UNIQUE 조건({@code V20261207_1__streaming_create_stream_sessions.sql})이 이 목록과 같아야 한다.
 */
public enum StreamSessionStatus {
    /** 송출 세션·자격증명을 만들었고 Publish 인증 전이다. */
    PREPARING,
    /** Publish 인증을 통과해 MediaMTX 연결 식별자가 있고 실제 송출 확인 전이다. */
    CONNECTING,
    /** 실제 송출이 확인됐다. */
    ACTIVE,
    /** 명시적 종료를 요청했고 연결 종료 확인 전이다. 확인이 실패하면 이 상태로 남아 다시 시도한다. */
    STOPPING,
    /** 정상적으로 끝났다(종료 요청·대체·송출 끊김·종료 확인). */
    CLOSED,
    /** 실제 송출 전에 실패했다(만료 정리·연결 실패·송출 확인 거부). */
    FAILED;

    /** 유효 세션 상태(ST-D012). 방송당 하나만 있을 수 있다. */
    public static final Set<StreamSessionStatus> VALID = EnumSet.of(PREPARING, CONNECTING, ACTIVE, STOPPING);

    /** 끝나지 않은 상태인지. */
    public boolean isValid() {
        return VALID.contains(this);
    }
}
