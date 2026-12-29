package com.yhs.livestreaming.recording.app;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 신규 제한이 시작되기 전에 만들어졌을 수 있는 파일의 목록(RC-D035 (8)). 디스크 제한과 용량 제한이 하나씩 가진다. 제한마다 한 번 모으고, 어느
 * 제한의 목록인지는 시작 시각으로 구분한다. {@link #collect}는 주기 검사 스레드에서만 부른다.
 */
class ExistingFiles {

    private static final Logger log = LoggerFactory.getLogger(ExistingFiles.class);

    /**
     * 이미 시작한 녹화의 파일이 만들어지기까지 기다리는 시간. MediaMTX는 첫 조각을 닫을 때 파일을 만들고, 송출이 멈춰 있으면 연결이 끊길
     * 때(실측 약 31초)까지 늦어진다. 시계가 바뀌어도 줄지 않게 단조 시계로 잰다.
     */
    static final Duration LATE_FILE_WAIT = Duration.ofSeconds(60);

    private record Listed(long since, Set<String> paths) {
    }

    private final RecordingFiles files;
    private final LongSupplier nanos;
    private volatile Listed listed;

    ExistingFiles(RecordingFiles files, LongSupplier nanos) {
        this.files = files;
        this.nanos = nanos;
    }

    /** 실패하면 다음 검사에서 다시 한다. 읽는 동안 Hook이 기다리지 않게 잠그지 않는다. */
    void collect(long blockedSince) {
        if (of(blockedSince) != null || nanos.getAsLong() - blockedSince < LATE_FILE_WAIT.toNanos()) {
            return;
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
        listed = new Listed(blockedSince, found.get());
    }

    /** 그 제한의 목록. 아직 모으지 못했으면 null이다. */
    Set<String> of(long blockedSince) {
        Listed now = listed;
        return now != null && now.since() == blockedSince ? now.paths() : null;
    }
}
