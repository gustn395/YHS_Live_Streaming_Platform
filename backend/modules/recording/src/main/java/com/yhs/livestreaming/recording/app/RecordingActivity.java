package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.Recording;
import java.time.Duration;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 진행 중인 녹화가 없는지(RC-D046 (2)·(8)). 판정은 관찰 스레드가 하고 병합은 저장된 값만 읽으므로, 병합의 1초 검사가 Control API를 기다리지
 * 않는다. 조회에 실패했거나 목록을 요청한 지 30초를 넘겼으면 녹화 중으로 본다.
 */
@Component
public class RecordingActivity {

    private static final long FRESH = Duration.ofSeconds(30).toNanos();

    private record Judged(boolean idle, long at) {
    }

    private final RecordingMediaControl media;
    private final RecordingRepository recordings;
    private final LongSupplier nanos;
    private volatile Judged latest;

    @Autowired
    public RecordingActivity(RecordingMediaControl media, RecordingRepository recordings) {
        this(media, recordings, System::nanoTime);
    }

    RecordingActivity(RecordingMediaControl media, RecordingRepository recordings, LongSupplier nanos) {
        this.media = media;
        this.recordings = recordings;
        this.nanos = nanos;
    }

    /** @param askedAt 목록을 요청하기 직전의 단조 시각. 조회와 판정에 걸린 시간도 판정의 나이에 든다 */
    void update(PathListing listing, long askedAt) {
        latest = new Judged(judge(listing), askedAt);
    }

    void unknown() {
        latest = null;
    }

    /** 진행 중인 녹화가 없음을 확인했는지. 녹화 중이거나 모르면 false다. */
    public boolean isIdle() {
        Judged judged = latest;
        return judged != null && judged.idle() && nanos.getAsLong() - judged.at() <= FRESH;
    }

    private boolean judge(PathListing listing) {
        if (listing.foreign() || !listing.unknown().isEmpty()) {
            return false;
        }
        if (listing.publishing().isEmpty()) {
            return true;
        }
        Set<String> stopped = recordings.findOpen().stream()
                .filter(recording -> recording.getStopAppliedAt() != null && recording.getStopConfigRemovedAt() == null)
                .map(Recording::getStreamPathId).collect(Collectors.toSet());
        // DB에서 갈리면 조회하지 않는다. 보통의 녹화 중에는 여기서 끝난다
        return stopped.containsAll(listing.publishing().keySet())
                && listing.publishing().keySet().stream().allMatch(media::hasStop);
    }
}
