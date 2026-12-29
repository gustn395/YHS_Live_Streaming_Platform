package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.DiskGuard;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/** 녹화 디스크의 여유를 재서 {@link DiskGuard}에 넘기고 지금 판정을 알려 준다(RC-D030). 첫 주기 검사보다 먼저 물으면 그 자리에서 잰다. */
@Component
@EnableConfigurationProperties(RecordingProperties.class)
public class RecordingDiskMonitor {

    private static final Logger log = LoggerFactory.getLogger(RecordingDiskMonitor.class);

    private final RecordingFiles files;
    private final DiskGuard guard;
    private final ExistingFiles existing;
    private boolean checked;

    @Autowired
    public RecordingDiskMonitor(RecordingFiles files, RecordingProperties properties) {
        this(files, properties, System::nanoTime);
    }

    RecordingDiskMonitor(RecordingFiles files, RecordingProperties properties, LongSupplier nanos) {
        this.files = files;
        this.existing = new ExistingFiles(files, nanos);
        this.guard = new DiskGuard(properties.admissionThresholdBytes(), properties.stopThresholdBytes(),
                properties.unknownStopAfter(), nanos);
    }

    /** 한 번 재서 판정을 갱신한다. 횟수가 판정에 쓰이므로 10초 주기에서만 부른다. */
    public void check() {
        measure();
        DiskGuard.Verdict now = verdict();
        if (now.admissionBlock() != null) {
            existing.collect(now.blockedSince());
        }
    }

    private synchronized void measure() {
        checked = true;
        OptionalLong usable;
        try {
            usable = files.usableBytes();
        } catch (RuntimeException ex) {
            usable = OptionalLong.empty();
        }
        DiskGuard.Verdict before = guard.current();
        DiskGuard.Verdict after = guard.record(usable);
        if (before.admissionBlock() != after.admissionBlock() || before.runningStop() != after.runningStop()) {
            log.warn("녹화 디스크 판정 변경: 신규 제한={}, 진행 중 중지={}, 여유 바이트={}", after.admissionBlock(),
                    after.runningStop(), usable.isPresent() ? usable.getAsLong() : "조회 실패");
        }
    }

    /** 신규 제한 중이면 그 판정 정보. */
    public synchronized Optional<AdmissionBlock> admissionBlock() {
        DiskGuard.Verdict now = verdict();
        return now.admissionBlock() == null ? Optional.empty()
                : Optional.of(new AdmissionBlock(now.admissionBlock(), now.blockedSince(),
                        existing.of(now.blockedSince())));
    }

    /** 지금 판정. 기동 직후 주기 검사보다 먼저 온 Hook이 "아직 재지 않음" 때문에 영구히 제한되지 않게 한다. */
    public synchronized DiskGuard.Verdict verdict() {
        if (!checked) {
            measure();
        }
        return guard.current();
    }
}
