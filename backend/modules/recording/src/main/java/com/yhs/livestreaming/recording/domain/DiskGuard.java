package com.yhs.livestreaming.recording.domain;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.function.LongSupplier;

/**
 * 녹화 디스크의 여유 공간으로 신규 제한과 진행 중 중지를 판정한다(RC-D030). 조회는 하지 않고 조회 결과를 받아 상태만 바꾼다.
 * 상태는 메모리에만 있어 재시작하면 처음부터 다시 판정한다.
 */
public class DiskGuard {

    private static final int FAILURES_TO_BLOCK = 3;
    private static final int SUCCESSES_TO_RECOVER = 3;

    /**
     * @param admissionBlock 신규 녹화를 막는 이유. 허용이면 null
     * @param blockedSince   지금 제한이 시작된 때(단조 시계). 그 전에 시작된 파일은 기존 녹화다(RC-D026 (4)). 허용이면 null
     * @param runningStop    진행 중 녹화도 멈춰야 하는 이유. 아니면 null
     */
    public record Verdict(StopReason admissionBlock, Long blockedSince, StopReason runningStop) {
    }

    private final long admissionThreshold;
    private final long stopThreshold;
    private final long unknownStopNanos;
    /** 단조 시계. "실제 5분"이 시스템 시각 변경에 흔들리지 않게 한다. */
    private final LongSupplier nanos;

    private Verdict verdict;
    private boolean judged;
    /** 첫 정상 판정 전에 조회가 실패한 적이 있는지. 그러면 첫 성공 한 번으로 풀지 않는다. */
    private boolean blockedByFailure;
    private int failures;
    private long firstFailureNanos;
    private int recoveries;

    public DiskGuard(long admissionThreshold, long stopThreshold, Duration unknownStopAfter,
                     LongSupplier nanos) {
        if (stopThreshold <= 0 || admissionThreshold <= stopThreshold) {
            throw new IllegalArgumentException("디스크 기준은 신규 제한 > 진행 중 중지 > 0이어야 한다");
        }
        this.admissionThreshold = admissionThreshold;
        this.stopThreshold = stopThreshold;
        this.unknownStopNanos = unknownStopAfter.toNanos();
        this.nanos = nanos;
        // 첫 검사 전에는 용량을 모른다
        this.verdict = new Verdict(StopReason.DISK_UNKNOWN, nanos.getAsLong(), null);
    }

    /** 조회 결과를 반영한다. 조회에 실패했으면 빈 값을 넣는다. */
    public synchronized Verdict record(OptionalLong usable) {
        if (usable.isPresent()) {
            succeeded(usable.getAsLong());
        } else {
            failed();
        }
        return verdict;
    }

    public synchronized Verdict current() {
        return verdict;
    }

    private void succeeded(long usable) {
        failures = 0;
        boolean first = !judged;
        judged = true;
        StopReason running = usable < stopThreshold ? StopReason.DISK_LOW : null;
        if (usable < admissionThreshold) {
            recoveries = 0;
            block(StopReason.DISK_LOW, running);
            return;
        }
        recoveries++;
        if (first && !blockedByFailure || recoveries >= SUCCESSES_TO_RECOVER
                || verdict.admissionBlock() == null) {
            verdict = new Verdict(null, null, null);
        } else {
            verdict = new Verdict(verdict.admissionBlock(), verdict.blockedSince(), null);
        }
    }

    private void failed() {
        recoveries = 0;
        if (failures++ == 0) {
            firstFailureNanos = nanos.getAsLong();
        }
        if (!judged) {
            blockedByFailure = true;
        }
        StopReason running = verdict.runningStop();
        if (running == null && nanos.getAsLong() - firstFailureNanos >= unknownStopNanos) {
            running = StopReason.DISK_UNKNOWN;
        }
        if (!judged || failures >= FAILURES_TO_BLOCK || running != null) {
            block(StopReason.DISK_UNKNOWN, running);
        }
    }

    /** 이미 제한 중이면 시작 시각을 유지한다. 부족이 확인되면 이유를 부족으로 바꾸고, 조회 실패는 확인된 부족을 덮지 않는다. */
    private void block(StopReason reason, StopReason running) {
        boolean already = verdict.admissionBlock() != null;
        StopReason kept = already && reason == StopReason.DISK_UNKNOWN ? verdict.admissionBlock() : reason;
        verdict = new Verdict(kept, already ? verdict.blockedSince() : (Long) nanos.getAsLong(), running);
    }
}
