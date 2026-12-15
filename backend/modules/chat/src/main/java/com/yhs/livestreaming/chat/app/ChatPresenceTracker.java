package com.yhs.livestreaming.chat.app;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 이 서버에서 채팅 Topic을 구독 중인 연결의 현재 상태(CH-D044, 메모리). 저장소에 쓰는 값의 근거는 이것뿐이다.
 *
 * <p>등록·해제·종료는 서로 다른 스레드에서 순서가 바뀌어 알려질 수 있다. 그래서 같은 연결의 변경은 그 {@link Connection}의 잠금 안에서
 * 하나씩 처리하고, 알림의 종류가 아니라 <b>브로커에 지금 등록돼 있는지</b>로 판단한다. 끝난 연결은 다시 들어오지 않는다(CH-D045 (4)).
 * 잠금은 연결 단위이고 그 안에서 I/O를 하지 않는다. 바꾸는 메서드는 연결 집합이 실제로 바뀐 방송 ID를 돌려준다.
 */
@Component
public class ChatPresenceTracker {

    private final Map<Long, Set<String>> connectionsByBroadcast = new ConcurrentHashMap<>();

    /** 브로커에 그 구독이 지금 등록돼 있는지. 같은 연결의 구독만 묻는다. 메모리 조회여야 한다. */
    @FunctionalInterface
    public interface Registrations {

        boolean contains(long broadcastId, String subscriptionId);
    }

    /** WebSocket 연결 하나. 세션과 수명이 같아야 하므로 세션 속성에 둔다. */
    public static final class Connection {

        private final String id;
        private final Map<String, Long> broadcastBySubscription = new HashMap<>();
        private boolean ended;

        public Connection(String id) {
            this.id = id;
        }
    }

    Set<Long> subscribed(Connection connection, String subscriptionId, long broadcastId, Registrations registrations) {
        synchronized (connection) {
            if (connection.ended) {
                return Set.of();
            }
            Long current = connection.broadcastBySubscription.get(subscriptionId);
            if (current != null && registrations.contains(current, subscriptionId)) {
                // 브로커 registry는 이미 쓰는 ID의 새 구독을 등록하지 않는다. 다만 그 Destination의 조회 캐시가 있으면 캐시에는 넣어
                // 새 방송의 메시지도 갈 수 있는데, STOMP 규칙을 어긴 클라이언트에서만 생기므로 세지 않는다(module.md 2장)
                return Set.of();
            }
            Set<Long> changed = new HashSet<>();
            if (current != null) {
                remove(connection, subscriptionId, changed);
            }
            if (registrations.contains(broadcastId, subscriptionId)) {
                boolean first = !connection.broadcastBySubscription.containsValue(broadcastId);
                connection.broadcastBySubscription.put(subscriptionId, broadcastId);
                if (first) {
                    connectionsByBroadcast.compute(broadcastId, (id, connections) -> {
                        Set<String> joined = connections == null ? ConcurrentHashMap.newKeySet() : connections;
                        joined.add(connection.id);
                        return joined;
                    });
                    changed.add(broadcastId);
                }
            }
            return changed;
        }
    }

    Set<Long> unsubscribed(Connection connection, String subscriptionId, Registrations registrations) {
        synchronized (connection) {
            Long current = connection.broadcastBySubscription.get(subscriptionId);
            if (current == null || registrations.contains(current, subscriptionId)) {
                return Set.of(); // 같은 ID가 다시 등록된 뒤에 온 늦은 알림이다
            }
            Set<Long> changed = new HashSet<>();
            remove(connection, subscriptionId, changed);
            return changed;
        }
    }

    Set<Long> ended(Connection connection) {
        synchronized (connection) {
            connection.ended = true;
            Set<Long> changed = new HashSet<>();
            for (String subscriptionId : Set.copyOf(connection.broadcastBySubscription.keySet())) {
                remove(connection, subscriptionId, changed);
            }
            return changed;
        }
    }

    /** 그 방송을 추적에서 뺀다(방송 삭제). 연결과 구독은 그대로다. 추적 중이었으면 true. */
    boolean stopTracking(long broadcastId) {
        return connectionsByBroadcast.remove(broadcastId) != null;
    }

    Set<Long> broadcasts() {
        return Set.copyOf(connectionsByBroadcast.keySet());
    }

    Set<String> connections(long broadcastId) {
        Set<String> connections = connectionsByBroadcast.get(broadcastId);
        return connections == null ? Set.of() : new HashSet<>(connections);
    }

    /** 구독 하나를 지운다. 같은 방송의 다른 구독이 남아 있으면 연결은 그대로 둔다. 연결 잠금 안에서 부른다. */
    private void remove(Connection connection, String subscriptionId, Set<Long> changed) {
        Long broadcastId = connection.broadcastBySubscription.remove(subscriptionId);
        if (connection.broadcastBySubscription.containsValue(broadcastId)) {
            return;
        }
        connectionsByBroadcast.computeIfPresent(broadcastId, (id, connections) -> {
            if (connections.remove(connection.id)) {
                changed.add(id);
            }
            return connections.isEmpty() ? null : connections;
        });
    }
}
