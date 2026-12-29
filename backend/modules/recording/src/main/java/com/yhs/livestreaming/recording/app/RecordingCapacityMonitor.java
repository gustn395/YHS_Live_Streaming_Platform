package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.StopReason;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 다시보기의 집계 용량이 기준 이상이면 신규 녹화를 제한한다(RC-D055). 진행 중인 녹화는 멈추지 않으므로 실제 사용량의 절대 상한이 아니다. 디스크
 * 제한과는 따로 판정한다. 합계는 주기 검사마다 한 번만 조회하고 방송별 판정은 그 결과를 쓴다. 첫 검사보다 먼저 물으면 그 자리에서 조회한다.
 */
@Component
public class RecordingCapacityMonitor {

    private static final Logger log = LoggerFactory.getLogger(RecordingCapacityMonitor.class);

    private final LongSupplier storedBytes;
    private final long thresholdBytes;
    private final LongSupplier nanos;
    private final ExistingFiles existing;
    /** 마지막으로 시작한 조회와, 판정에 반영한 조회의 번호. */
    private long lastQuery;
    private long appliedQuery;
    private boolean checked;
    private boolean failing;
    /** 제한이 시작된 때(단조 시계). 제한하지 않으면 null이다. */
    private Long blockedSince;

    @Autowired
    public RecordingCapacityMonitor(UploadStore store, StorageProperties properties, RecordingFiles files) {
        this(store::sumStoredBytes, properties.admissionThresholdBytes(), files, System::nanoTime);
    }

    RecordingCapacityMonitor(LongSupplier storedBytes, long thresholdBytes, RecordingFiles files, LongSupplier nanos) {
        this.storedBytes = storedBytes;
        this.thresholdBytes = thresholdBytes;
        this.nanos = nanos;
        this.existing = new ExistingFiles(files, nanos);
    }

    /** 합계를 조회해 판정을 갱신한다. 조회에 실패하면 예외 없이 마지막 판정을 유지한다. */
    public void check() {
        measure();
        blockedSince().ifPresent(existing::collect);
    }

    /**
     * 주기 검사와 첫 검사 전의 Hook이 함께 부를 수 있다. 조회를 줄 세우면 DB가 느릴 때 기존 녹화의 한도·디스크 검사가 Hook의 조회까지 기다리므로,
     * 잠그지 않고 조회한 뒤 먼저 시작한 조회의 늦은 결과를 버린다.
     */
    private void measure() {
        long query = nextQuery();
        long bytes;
        try {
            bytes = storedBytes.getAsLong();
        } catch (RuntimeException ex) {
            queryFailed(query, ex);
            return;
        }
        record(query, bytes);
    }

    private synchronized long nextQuery() {
        return ++lastQuery;
    }

    private synchronized void queryFailed(long query, RuntimeException ex) {
        if (query > appliedQuery && !failing) {
            failing = true;
            log.warn("다시보기 용량을 조회하지 못해 마지막 판정을 유지한다: 신규 제한={}, type={}", blockedSince != null,
                    ex.getClass().getName());
        }
    }

    private synchronized void record(long query, long bytes) {
        if (query < appliedQuery) {
            return;
        }
        appliedQuery = query;
        checked = true;
        failing = false;
        boolean full = bytes >= thresholdBytes;
        if (full != (blockedSince != null)) {
            blockedSince = full ? nanos.getAsLong() : null;
            log.warn("다시보기 용량 판정 변경: 신규 제한={}, 집계 바이트={}, 기준={}", full, bytes, thresholdBytes);
        }
    }

    private synchronized Optional<Long> blockedSince() {
        return Optional.ofNullable(blockedSince);
    }

    private synchronized boolean isChecked() {
        return checked;
    }

    /** 신규 제한 중이면 그 판정 정보. */
    public Optional<AdmissionBlock> admissionBlock() {
        if (!isChecked()) {
            measure();
        }
        return blockedSince().map(since -> new AdmissionBlock(StopReason.STORAGE_LIMIT, since, existing.of(since)));
    }
}
