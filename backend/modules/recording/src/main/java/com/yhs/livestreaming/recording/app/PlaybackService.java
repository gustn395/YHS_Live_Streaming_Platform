package com.yhs.livestreaming.recording.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 재생 URL 발급(RC-D082). 공개 자격 → 객체 확인 → 서명 순서다. 객체를 확인하는 동안 트랜잭션과 DB 연결을 잡지 않는다. 자격을 확인한 뒤 커밋된
 * 삭제·탈퇴와 겹친 요청은 허용하지만, 만료는 서명하기 직전에 다시 본다.
 */
@Service
public class PlaybackService {

    private static final Logger log = LoggerFactory.getLogger(PlaybackService.class);
    private static final Duration LONGEST = Duration.ofHours(1);
    /** 남은 시간을 계산하고 서명하는 사이에 초가 바뀌어도 녹화 만료를 넘지 않게 한다. */
    private static final int MARGIN_SECONDS = 1;

    private final ReplayQueryService replays;
    private final PlaybackCheck check;
    private final PlaybackStorage storage;
    private final Clock clock;

    public PlaybackService(ReplayQueryService replays, PlaybackCheck check, PlaybackStorage storage, Clock clock) {
        this.replays = replays;
        this.check = check;
        this.storage = storage;
        this.clock = clock;
    }

    /**
     * @throws com.yhs.livestreaming.global.error.BusinessException 볼 수 없음·만료(404), 객체 없음(404), 확인하지 못함·한도 초과(503)
     */
    public PlaybackUrl issue(long recordingId) {
        Replay replay = replays.getVisible(recordingId);
        if (!storage.isConfigured()) {
            throw RecordingErrorCode.STORAGE_UNAVAILABLE.toException();
        }
        if (!check.exists(replay.row().objectKey())) {
            log.error("공개한 다시보기의 객체가 Storage에 없다: recordingId={}", recordingId);
            throw RecordingErrorCode.FILE_NOT_FOUND.toException();
        }
        Duration validFor = validFor(replay.expiresAt());
        if (validFor.isZero()) {
            throw RecordingErrorCode.NOT_FOUND.toException();
        }
        try {
            return storage.sign(replay.row().objectKey(), validFor);
        } catch (RuntimeException ex) {
            log.error("재생 URL에 서명하지 못했다: recordingId={}, type={}", recordingId, ex.getClass().getName());
            throw RecordingErrorCode.STORAGE_UNAVAILABLE.toException();
        }
    }

    private Duration validFor(Instant expiresAt) {
        long seconds = Duration.between(clock.instant(), expiresAt).toSeconds() - MARGIN_SECONDS;
        return Duration.ofSeconds(Math.max(0, Math.min(seconds, LONGEST.toSeconds())));
    }
}
