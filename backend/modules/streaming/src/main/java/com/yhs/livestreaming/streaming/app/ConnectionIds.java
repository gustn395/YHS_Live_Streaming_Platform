package com.yhs.livestreaming.streaming.app;

import java.util.Optional;
import java.util.UUID;

/**
 * 미디어 서버 연결 ID 정규화(RF-02 F14). 발행 인가·발행 신호·시작·종료·대사가 같은 판정을 쓴다. 정규 UUID 표기(8-4-4-4-12 hex,
 * 대소문자 무관)만 받고 소문자 표기(저장 값과 같은 표기)의 UUID를 돌려준다.
 */
final class ConnectionIds {

    private ConnectionIds() {
    }

    /** {@code UUID.fromString}은 짧은 구획·앞자리 0이 붙은 긴 구획도 받으므로, 되돌린 표기와 다시 비교한다. null이면 빈 값이다. */
    static Optional<UUID> canonical(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equalsIgnoreCase(value) ? Optional.of(parsed) : Optional.empty();
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
