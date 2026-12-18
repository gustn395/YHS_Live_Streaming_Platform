package com.yhs.livestreaming.chat.in.websocket;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;

/**
 * Simple Broker의 구독 registry에 조회 캐시와 독립된 등록 기록을 더한다(CH-D066). 접속자 수 집계와 구독 등록 확인은 이 기록으로 판정한다.
 * 메시지를 보낼 대상은 그대로 Spring의 조회({@code findSubscriptions})가 정한다.
 *
 * <p>Spring 7.0.11의 구독 추가는 세션 registry에 넣은 뒤 그때 있는 조회 캐시 항목에 넣는 두 단계다. 그 사이에 같은 구독의 해제가 끝나면 해제된
 * 구독이 캐시에 다시 들어가, 캐시를 거치는 조회는 등록되지 않은 구독을 등록된 것처럼 돌려준다. 그래서 (1) 한 세션의 추가·해제·전체 해제를 그
 * 세션 키 하나의 {@link ConcurrentHashMap#compute} 안에서 Spring 처리와 함께 실행해 기록과 실제 등록이 같은 순서로 바뀌게 하고, (2) 판정은
 * 캐시가 아니라 이 기록을 읽는다. (1) 때문에 같은 세션 안에서는 두 단계 사이에 해제가 끼지 못한다.
 *
 * <p>잠금은 세션 키 단위다. 메시지 조회와 기록 읽기는 잠그지 않는다. 다른 세션은 {@link ConcurrentHashMap}의 같은 해시 칸에 있을 때만 잠깐
 * 기다린다. 기록 값은 바꾸지 않는 Map으로 통째로 바꾸므로 읽는 쪽은 잠금 없이 일관된 값을 본다. 구독이 없는 세션은 기록에서 지운다.
 *
 * <p>Spring 의존(상속한 protected 메서드와 그 의미)은 이 클래스에만 둔다. 이미 쓰는 구독 ID의 추가는 Spring처럼 기록하지 않고, Spring 처리도
 * 그대로 부른다(메시지 전달 동작은 바꾸지 않는다).
 *
 * <p>연결 종료 뒤에 늦게 처리된 SUBSCRIBE는 Spring에도 넘기지 않는다. 넘기면 Spring이 그 세션의 구독을 다시 만들고, 그 세션에는 다시 정리할
 * 종료가 오지 않아 서버가 꺼질 때까지 남는다. 종료 여부는 {@link SessionEndMarker}가 세션 속성에 단 표시로 보고, 그 확인은 추가와 같은 세션
 * 잠금 안에서 한다. 표시는 소켓 종료 뒤 브로커의 마지막 전체 해제보다 먼저 달리므로, 표시를 보지 못하고 들어간 추가는 그 해제가 지운다.
 */
class RecordedSubscriptionRegistry extends DefaultSubscriptionRegistry {

    /** 세션 ID → (구독 ID → Destination). 값은 바꾸지 않는다. */
    private final ConcurrentHashMap<String, Map<String, String>> records = new ConcurrentHashMap<>();

    /** 그 세션의 그 구독 ID가 그 Destination으로 지금 등록돼 있는지. 잠그지 않는다. */
    boolean registered(String sessionId, String subscriptionId, String destination) {
        Map<String, String> subscriptions = records.get(sessionId);
        return subscriptions != null && destination.equals(subscriptions.get(subscriptionId));
    }

    /** 지금 기록 전체(세션 → 구독 ID → Destination). 검증용이다. */
    Map<String, Map<String, String>> snapshot() {
        return Map.copyOf(records);
    }

    @Override
    protected void addSubscriptionInternal(String sessionId, String subscriptionId, String destination,
                                           Message<?> message) {
        records.compute(sessionId, (id, current) -> {
            if (SessionEndMarker.ended(message)) {
                return current; // 끝난 세션: Spring에도 등록하지 않는다. 다시 정리할 종료가 오지 않아 남기 때문이다
            }
            super.addSubscriptionInternal(sessionId, subscriptionId, destination, message);
            if (current != null && current.containsKey(subscriptionId)) {
                return current; // Spring도 이미 쓰는 ID의 새 구독을 등록하지 않는다
            }
            Map<String, String> next = current == null ? new HashMap<>() : new HashMap<>(current);
            next.put(subscriptionId, destination);
            return Map.copyOf(next);
        });
    }

    @Override
    protected void removeSubscriptionInternal(String sessionId, String subscriptionId, Message<?> message) {
        records.compute(sessionId, (id, current) -> {
            super.removeSubscriptionInternal(sessionId, subscriptionId, message);
            if (current == null || !current.containsKey(subscriptionId)) {
                return current;
            }
            Map<String, String> next = new HashMap<>(current);
            next.remove(subscriptionId);
            return next.isEmpty() ? null : Map.copyOf(next);
        });
    }

    @Override
    public void unregisterAllSubscriptions(String sessionId) {
        records.compute(sessionId, (id, current) -> {
            super.unregisterAllSubscriptions(sessionId);
            return null;
        });
    }
}
