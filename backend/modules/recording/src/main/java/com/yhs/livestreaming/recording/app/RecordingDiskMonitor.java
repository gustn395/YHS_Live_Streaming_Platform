package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.DiskGuard;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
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

    /**
     * 이미 시작한 녹화의 파일이 만들어지기까지 기다리는 시간. MediaMTX는 첫 조각을 닫을 때 파일을 만들고, 송출이 멈춰 있으면 연결이 끊길
     * 때(실측 약 31초)까지 늦어진다. 시계가 바뀌어도 줄지 않게 단조 시계로 잰다.
     */
    static final Duration LATE_FILE_WAIT = Duration.ofSeconds(60);

    /**
     * 신규 제한 하나의 판정 정보. 셋은 항상 같은 제한의 것이다.
     *
     * @param since    제한이 시작된 때(단조 시계)
     * @param existing 제한 전에 시작했을 수 있는 파일의 상대 경로. 아직 모으지 못했으면 null이고, 빈 목록과 다르다
     */
    public record AdmissionBlock(StopReason reason, long since, Set<String> existing) {

        /** 제한이 시작된 뒤에 만들어진 파일임을 목록으로 확인했는지(RC-D035 (8)). */
        public boolean isCreatedAfter(RecordingFile file) {
            return existing != null && !existing.contains(file.relativePath());
        }
    }

    private final RecordingFiles files;
    private final DiskGuard guard;
    private final LongSupplier nanos;
    private boolean checked;
    private Set<String> existing;

    @Autowired
    public RecordingDiskMonitor(RecordingFiles files, RecordingProperties properties) {
        this(files, properties, System::nanoTime);
    }

    RecordingDiskMonitor(RecordingFiles files, RecordingProperties properties, LongSupplier nanos) {
        this.files = files;
        this.nanos = nanos;
        this.guard = new DiskGuard(properties.admissionThresholdBytes(), properties.stopThresholdBytes(),
                properties.unknownStopAfter(), nanos);
    }

    /** 한 번 재서 판정을 갱신한다. 횟수가 판정에 쓰이므로 10초 주기에서만 부른다. */
    public void check() {
        measure();
        listExisting();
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
        if (after.admissionBlock() == null) {
            existing = null; // 다시 제한되면 새로 모은다
        }
        if (before.admissionBlock() != after.admissionBlock() || before.runningStop() != after.runningStop()) {
            log.warn("녹화 디스크 판정 변경: 신규 제한={}, 진행 중 중지={}, 여유 바이트={}", after.admissionBlock(),
                    after.runningStop(), usable.isPresent() ? usable.getAsLong() : "조회 실패");
        }
    }

    /** 제한마다 한 번 모은다. 실패하면 다음 검사에서 다시 한다. 읽는 동안 Hook이 기다리지 않게 잠그지 않는다. */
    private void listExisting() {
        long since;
        synchronized (this) {
            DiskGuard.Verdict now = guard.current();
            if (now.admissionBlock() == null || existing != null || nanos.getAsLong() - now.blockedSince() < LATE_FILE_WAIT.toNanos()) {
                return;
            }
            since = now.blockedSince();
        }
        Optional<Set<String>> found;
        try {
            found = files.listAll();
        } catch (RuntimeException ex) {
            found = Optional.empty();
        }
        if (found.isEmpty()) {
            log.warn("신규 제한 중 녹화 폴더 전체를 읽지 못했다(다음 검사에 다시 읽는다). 그동안 새 녹화는 멈추되 확정하지 않는다");
            return;
        }
        synchronized (this) {
            DiskGuard.Verdict now = guard.current();
            if (now.admissionBlock() != null && now.blockedSince() == since) {
                existing = found.get();
            }
        }
    }

    /** 신규 제한 중이면 그 판정 정보. */
    public synchronized Optional<AdmissionBlock> admissionBlock() {
        DiskGuard.Verdict now = verdict();
        return now.admissionBlock() == null ? Optional.empty()
                : Optional.of(new AdmissionBlock(now.admissionBlock(), now.blockedSince(), existing));
    }

    /** 지금 판정. 기동 직후 주기 검사보다 먼저 온 Hook이 "아직 재지 않음" 때문에 영구히 제한되지 않게 한다. */
    public synchronized DiskGuard.Verdict verdict() {
        if (!checked) {
            measure();
        }
        return guard.current();
    }
}
