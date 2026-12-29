package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.Overrun.Cause;
import com.yhs.livestreaming.recording.domain.Overrun.Stop;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 한도를 넘긴 양과 원인(RC-D044, RC-T011). */
class OverrunTest {

    private static final Instant T0 = Instant.parse("2026-12-29T00:00:00Z");
    private static final Duration LIMIT = Duration.ofSeconds(100);

    private static ScannedFile file(long from, long seconds, long bytes) {
        TrackScan track = new TrackScan(1, 0, seconds * 1_000_000, List.of(), List.of(), 0, 0);
        return new ScannedFile(1, T0.plusSeconds(from), T0, bytes,
                new FileScan(FileScan.Damage.NONE, List.of(), track, track));
    }

    private static Overrun of(List<ScannedFile> files, long maxBytes, Stop stop) {
        return Overrun.of(files, LIMIT, maxBytes, stop);
    }

    @Test
    void exactlyTheLimitIsNotOver() {
        Overrun overrun = of(List.of(file(0, 100, 1_000)), 1_000, new Stop(null, null));
        assertThat(overrun.cause()).isEqualTo(Cause.NONE);
        assertThat(overrun.reachedAt()).isNull();
    }

    /** 무송출 시간은 세지 않으므로 두 번째 파일의 40초에서 한도에 닿는다. */
    @Test
    void theLimitIsReachedInTheActualRecordingTime() {
        List<ScannedFile> files = List.of(file(0, 60, 10), file(1_000, 70, 10));
        Overrun overrun = of(files, 1_000, new Stop(T0.plusSeconds(1_045), T0.plusSeconds(1_046)));
        assertThat(overrun.reachedAt()).isEqualTo(T0.plusSeconds(1_040));
        assertThat(overrun.overMs()).isEqualTo(30_000);
        assertThat(overrun.estimated()).isFalse();
        assertThat(overrun.cause()).as("30초까지는 정상").isEqualTo(Cause.WITHIN_ALLOWANCE);
    }

    @Test
    void separatesALateRequestFromALateApplication() {
        List<ScannedFile> files = List.of(file(0, 200, 10));
        assertThat(of(files, 1_000, new Stop(T0.plusSeconds(131), T0.plusSeconds(132))).cause())
                .isEqualTo(Cause.REQUEST_DELAYED);
        assertThat(of(files, 1_000, new Stop(T0.plusSeconds(105), T0.plusSeconds(190))).cause())
                .isEqualTo(Cause.STOP_DELAYED);
        assertThat(of(files, 1_000, new Stop(null, null)).cause()).isEqualTo(Cause.UNKNOWN);
        assertThat(of(files, 1_000, new Stop(T0.plusSeconds(105), null)).cause()).as("언제 멈췄는지 모른다")
                .isEqualTo(Cause.UNKNOWN);
    }

    /** 앞 파일의 끝에서 정확히 닿았으면 그때부터 센다. 다시 연결할 때까지의 무송출은 초과도 지연도 아니다(RC-D044 (3)). */
    @Test
    void theLimitMayBeReachedExactlyAtTheEndOfAFile() {
        List<ScannedFile> files = List.of(file(0, 100, 10), file(1_000, 40, 10));
        Overrun byTime = of(files, 1_000, new Stop(T0.plusSeconds(1_030), T0.plusSeconds(1_040)));
        assertThat(byTime.reachedAt()).isEqualTo(T0.plusSeconds(100));
        assertThat(byTime.overMs()).isEqualTo(40_000);
        assertThat(byTime.cause()).as("녹화 시간으로 정확히 30초 뒤에 요청했다").isEqualTo(Cause.STOP_DELAYED);
        assertThat(of(files, 1_000, new Stop(T0.plusSeconds(1_031), T0.plusSeconds(1_040))).cause())
                .isEqualTo(Cause.REQUEST_DELAYED);

        Overrun bySize = of(List.of(file(0, 50, 1_000), file(1_000, 40, 1)), 1_000, new Stop(null, null));
        assertThat(bySize.reachedAt()).isEqualTo(T0.plusSeconds(50));
        assertThat(bySize.overMs()).isEqualTo(40_000);
        assertThat(bySize.overBytes()).isEqualTo(1);
        assertThat(bySize.estimated()).as("파일의 끝이라 어림하지 않았다").isFalse();
    }

    @Test
    void exactlyTheLimitOverTwoFilesIsNotOver() {
        assertThat(of(List.of(file(0, 60, 500), file(1_000, 40, 500)), 1_000, new Stop(null, null)).cause())
                .isEqualTo(Cause.NONE);
    }

    /** 크기로 먼저 닿은 때는 파일 안에서 비율로 어림한다. */
    @Test
    void theSizeLimitIsEstimated() {
        Overrun overrun = of(List.of(file(0, 80, 2_000)), 1_000, new Stop(T0.plusSeconds(50), T0.plusSeconds(51)));
        assertThat(overrun.reachedAt()).isEqualTo(T0.plusSeconds(40));
        assertThat(overrun.overMs()).isEqualTo(40_000);
        assertThat(overrun.overBytes()).isEqualTo(1_000);
        assertThat(overrun.estimated()).isTrue();
        assertThat(overrun.cause()).isEqualTo(Cause.STOP_DELAYED);
    }
}
