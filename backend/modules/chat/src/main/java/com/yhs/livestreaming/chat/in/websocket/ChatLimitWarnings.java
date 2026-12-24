package com.yhs.livestreaming.chat.in.websocket;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 구독·연결 제한 WARN 로그(CH-D055 (9)). 사유와 억제 건수만 남기고(IP·쿠키·토큰·세션 ID는 받지도 않는다), 사유별 60초에 한 번으로 억제해
 * 반복 요청이 로그를 채우지 못하게 한다.
 */
final class ChatLimitWarnings {

    private static final Logger log = LoggerFactory.getLogger(ChatLimitWarnings.class);
    private static final Duration INTERVAL = Duration.ofSeconds(60);

    enum Reason {
        /** 연결당 누적 구독 상한 초과(CH-D054). */
        SUBSCRIPTION_LIMIT,
        /** IP별 동시 연결 상한 초과(CH-D055). */
        CONNECTION_LIMIT,
        /** 연결 성립 대기를 예약하지 못해 자리를 바로 반환했다. */
        SLOT_TIMER_REJECTED,
        /** 종료 대기열이 가득 차 마감이 지난 연결을 바로 닫지 못했다(CH-D070). */
        CLOSE_QUEUE_FULL
    }

    private record Window(Instant until, long suppressed) {
    }

    private final Clock clock;
    private final Map<Reason, Window> windows = new EnumMap<>(Reason.class);

    ChatLimitWarnings(Clock clock) {
        this.clock = clock;
    }

    void warn(Reason reason) {
        Instant now = clock.instant();
        long suppressed;
        synchronized (windows) {
            Window window = windows.get(reason);
            if (window != null && now.isBefore(window.until())) {
                windows.put(reason, new Window(window.until(), window.suppressed() + 1));
                return;
            }
            suppressed = window == null ? 0 : window.suppressed();
            windows.put(reason, new Window(now.plus(INTERVAL), 0));
        }
        log.warn("채팅 WebSocket 자원 제한(사유={}, 직전 창 억제 {}건)", reason, suppressed);
    }
}
