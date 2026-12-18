package com.yhs.livestreaming.comment;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 경쟁 순서를 정하는 멈춤 지점(CM-D026 (2)·(3)). 서버 스레드는 공개 계약·저장소 대역 안에서 {@link #reach}를 부르고, 현재 요청의
 * {@link CommentHttpFixtures#GATE_HEADER} 값과 지점 이름이 등록한 게이트와 같을 때만 멈춘다. 헤더가 없는 요청과 테스트 스레드(요청
 * 문맥 없음)의 호출은 그대로 지나간다. 테스트는 도달을 기다려 확인한 뒤에만 다음 단계로 가므로 요청 도착 순서에 기대지 않는다.
 * 모든 대기는 {@link CommentHttpFixtures#WAIT}로 제한하고, {@link #releaseAll}로 남은 대기를 푼다.
 */
final class RaceGates {

    /** 한 요청의 한 지점. */
    static final class Gate {
        private final String point;
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        private Gate(String point) {
            this.point = point;
        }
    }

    private final Map<String, Gate> gates = new ConcurrentHashMap<>();

    /** 요청 {@code name}이 {@code point}에 오면 멈추게 한다. */
    void open(String name, String point) {
        if (gates.putIfAbsent(name, new Gate(point)) != null) {
            throw new IllegalStateException("이미 등록한 게이트: " + name);
        }
    }

    /** 서버 스레드에서 부른다. 제한 시간 안에 풀리지 않으면 예외로 요청을 끝낸다(테스트 단언이 실패한다). */
    void reach(String point) {
        String name = currentGate();
        Gate gate = name == null ? null : gates.get(name);
        if (gate == null || !gate.point.equals(point)) {
            return;
        }
        gate.arrived.countDown();
        await(gate.release, "게이트 해제 대기 초과: " + name);
    }

    /** 테스트 스레드: 요청이 그 지점에 실제로 도달할 때까지 기다린다. */
    void awaitArrived(String name) {
        await(gate(name).arrived, "게이트 도달 대기 초과: " + name);
    }

    void release(String name) {
        gate(name).release.countDown();
    }

    /** 실패했을 때도 서버 스레드가 남지 않도록 모든 대기를 푼다. */
    void releaseAll() {
        gates.values().forEach(gate -> gate.release.countDown());
        gates.clear();
    }

    private Gate gate(String name) {
        Gate gate = gates.get(name);
        if (gate == null) {
            throw new IllegalStateException("등록하지 않은 게이트: " + name);
        }
        return gate;
    }

    private static String currentGate() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            return servlet.getRequest().getHeader(CommentHttpFixtures.GATE_HEADER);
        }
        return null;
    }

    private static void await(CountDownLatch latch, String message) {
        try {
            if (!latch.await(CommentHttpFixtures.WAIT.toSeconds(), TimeUnit.SECONDS)) {
                throw new IllegalStateException(message);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(message, e);
        }
    }
}
