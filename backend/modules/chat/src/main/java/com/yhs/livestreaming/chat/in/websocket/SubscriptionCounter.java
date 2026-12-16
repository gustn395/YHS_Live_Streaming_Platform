package com.yhs.livestreaming.chat.in.websocket;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 한 WebSocket 연결이 요청한 SUBSCRIBE의 누적 횟수(CH-D054). 줄이는 방법이 없다: 해제하거나 거부돼도 그대로다. 세션 속성에만 있어 연결과 함께
 * 사라진다.
 */
final class SubscriptionCounter {

    private final AtomicInteger count = new AtomicInteger();

    /** 한 번 세고 상한 안이면 참. 확인과 증가가 한 연산이라 동시에 불려도 참은 {@code max}번을 넘지 않는다. */
    boolean tryCount(int max) {
        return count.getAndUpdate(current -> current < max ? current + 1 : current) < max;
    }
}
