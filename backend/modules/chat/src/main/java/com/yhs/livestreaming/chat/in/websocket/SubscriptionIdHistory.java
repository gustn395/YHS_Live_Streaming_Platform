package com.yhs.livestreaming.chat.in.websocket;

import java.util.HashMap;
import java.util.Map;

/**
 * 한 WebSocket 연결이 쓴 구독 ID의 이력(CH-D041 (5)·(6)). 처음 쓴 한 번만 확인해 줄 수 있게 한다. 연결이 끝날 때까지 지우지 않으므로 크기를
 * 제한한다: 서로 다른 ID가 {@value #MAX_IDS}개를 넘거나 {@value #MAX_ID_LENGTH}자보다 긴 ID가 오면 그 연결의 확인을 끈다. 그 뒤에는 재사용을
 * 알 수 없으므로 다시 켜지 않고 이력도 비운다.
 *
 * <p>개수 확인·기록·끄기와 "확인 가능 판정 + 발행"을 같은 잠금으로 묶는다. 그래서 꺼지거나 재사용된 뒤에는, 먼저 처리를 시작한 구독이라도
 * 확인이 나가지 않는다. 발행은 보통 아웃바운드 채널의 큐에 넣는 것까지라 잠금이 짧다. 잠금 밖으로 옮기면 이 보장이 깨진다.
 */
final class SubscriptionIdHistory {

    private static final int MAX_IDS = 100;
    private static final int MAX_ID_LENGTH = 128;

    /** 구독 ID → 한 번만 쓰였는지. */
    private final Map<String, Boolean> ids = new HashMap<>();
    private boolean disabled;

    /** 구독 ID 사용을 적는다. 브로커가 그 구독을 처리하기 전에 부른다. */
    synchronized void recordUse(String subscriptionId) {
        if (disabled) {
            return;
        }
        if (subscriptionId.length() > MAX_ID_LENGTH
                || (ids.size() == MAX_IDS && !ids.containsKey(subscriptionId))) {
            disabled = true;
            ids.clear();
            return;
        }
        ids.merge(subscriptionId, Boolean.TRUE, (known, again) -> Boolean.FALSE);
    }

    /** 이 연결에서 한 번만 쓰인 ID이고 확인이 꺼지지 않았을 때만 {@code confirmation}을 실행한다. */
    synchronized void confirmIfUsedOnce(String subscriptionId, Runnable confirmation) {
        if (Boolean.TRUE.equals(ids.get(subscriptionId))) {
            confirmation.run();
        }
    }
}
