package com.yhs.livestreaming.chat.in.websocket;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Future;
import org.springframework.scheduling.TaskScheduler;

/**
 * 같은 클라이언트 IP(IPv6는 /64)의 동시 채팅 연결 수를 서버 메모리에서 센다(CH-D055). 성립한 연결뿐 아니라 핸드셰이크를 위해 확보한 자리도
 * 센다. 서버 전체 연결 수의 상한이 아니다.
 *
 * <p>IP별 증가·감소·0건 제거는 {@link ConcurrentHashMap}의 키 단위 원자 연산 하나로 한다. 자리마다 상태를 두고({@link Slot}) 한 번만 줄인다.
 */
final class ChatConnectionLimiter {

    private final int maxPerSubject;
    private final TaskScheduler scheduler;
    private final Duration establishTimeout;
    private final ChatLimitWarnings warnings;
    private final ConcurrentMap<String, Integer> slots = new ConcurrentHashMap<>();

    /** @param establishTimeout 101 응답 뒤 연결 성립 통지를 기다리는 시간. 지나면 자리를 반환한다 */
    ChatConnectionLimiter(int maxPerSubject, TaskScheduler scheduler, Duration establishTimeout,
                          ChatLimitWarnings warnings) {
        this.maxPerSubject = maxPerSubject;
        this.scheduler = scheduler;
        this.establishTimeout = establishTimeout;
        this.warnings = warnings;
    }

    /** 자리를 하나 확보한다. 상한이면 비어 있다. 받은 쪽은 어떤 경로로 끝나든 {@link Slot#release()}에 닿게 해야 한다. */
    Optional<Slot> tryAcquire(String subject) {
        boolean[] acquired = new boolean[1];
        slots.compute(subject, (key, used) -> {
            int current = used == null ? 0 : used;
            acquired[0] = current < maxPerSubject;
            return acquired[0] ? Integer.valueOf(current + 1) : used;
        });
        return acquired[0] ? Optional.of(new Slot(subject)) : Optional.empty();
    }

    private void giveBack(String subject) {
        slots.computeIfPresent(subject, (key, used) -> used == 1 ? null : used - 1);
    }

    int inUse(String subject) {
        return slots.getOrDefault(subject, 0);
    }

    int trackedSubjects() {
        return slots.size();
    }

    /**
     * 연결 자리 하나. 확보 → 성립 → 반환으로만 바뀌고, 성립하지 않고 바로 반환될 수도 있다. 연결 성립·시간 초과·종료가 서로 다른 스레드에서
     * 겹쳐도 상태 확인·변경·예약 취소·차감을 같은 잠금으로 묶어, 성립과 시간 초과 중 하나만 이기고 차감은 한 번만 한다.
     */
    final class Slot {

        private enum State { RESERVED, ESTABLISHED, RELEASED }

        private final String subject;
        private volatile State state = State.RESERVED;
        private Future<?> timeout;

        private Slot(String subject) {
            this.subject = subject;
        }

        /**
         * 101 응답 뒤 연결 성립을 기다린다. Tomcat은 101을 보내다 실패하면 WebSocket 시작·종료 통지를 모두 보내지 않을 수 있어, 시간 안에
         * 성립하지 않으면 반환한다. 예약하지 못하면 자리가 남을 수 있으므로 바로 반환한다(그 뒤 성립한 연결은 닫힌다).
         */
        synchronized void awaitEstablishment() {
            if (state != State.RESERVED || timeout != null) {
                return;
            }
            try {
                timeout = scheduler.schedule(this::expire, scheduler.getClock().instant().plus(establishTimeout));
            } catch (RuntimeException rejected) { // 실행기 종료·거부
                warnings.warn(ChatLimitWarnings.Reason.SLOT_TIMER_REJECTED);
                release();
            }
        }

        /** 연결이 성립했다. 이미 반환된 자리면 거짓이고 그 연결은 쓰면 안 된다. */
        synchronized boolean establish() {
            if (state != State.RESERVED) {
                return false;
            }
            state = State.ESTABLISHED;
            cancelTimeout();
            return true;
        }

        boolean isEstablished() {
            return state == State.ESTABLISHED;
        }

        /** 자리를 반환한다. 여러 번 불려도 한 번만 줄인다. */
        synchronized void release() {
            if (state == State.RELEASED) {
                return;
            }
            state = State.RELEASED;
            cancelTimeout();
            giveBack(subject);
        }

        private synchronized void expire() {
            if (state == State.RESERVED) {
                release();
            }
        }

        /** 취소된 작업은 스케줄러의 제거 정책(removeOnCancel)에 따라 큐에서도 빠진다. */
        private void cancelTimeout() {
            if (timeout != null) {
                timeout.cancel(false);
                timeout = null;
            }
        }
    }
}
