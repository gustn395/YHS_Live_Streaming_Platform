package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.BROADCAST;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static com.yhs.livestreaming.recording.app.RecordingFixture.order;
import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** 중지 경계는 이름의 시각이 아니라 등록 순서와 중지 확인으로 정한다(RC-D036). 정상 파일을 지우거나 초과 파일을 포함하지 않는다. */
class RecordingBoundaryTest {

    private final RecordingFixture f = new RecordingFixture(Duration.ofMinutes(10), 1_000);

    private String live(String connection, Instant since) {
        f.media.paths.put(PATH, MediaPath.publishing(connection, since, VideoCodec.H264));
        String file = f.writeFile(since, 10);
        f.created(file);
        return file;
    }

    /** 첫 파일이 용량 한도에 닿아 중지를 저장한 방송. */
    private String stopped() {
        String file = live("c1", BOOT);
        f.files.put(file, 1_000, f.clock.instant());
        f.tick();
        assertThat(f.recording().isStopRequested()).isTrue();
        return file;
    }

    private void end() {
        f.broadcast(BroadcastState.ENDED);
        f.media.paths.remove(PATH);
    }

    private Inclusion inclusionOf(String file) {
        RecordingSegment segment = f.segments().stream().filter(s -> s.getRelativePath().equals(file)).findFirst()
                .orElseThrow();
        return f.recording().inclusionOf(segment);
    }

    /** 끝난 방송은 증명하지 못한 채 경계를 정한다. 확정이 아니므로 파일을 초과로 보지 않고 남긴다(RC-D061). */
    private void assertForcedButPreserved(String... files) {
        assertThat(f.recording().isBoundaryForced()).isTrue();
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.files.deleted).isEmpty();
        assertThat(f.files.content).containsKeys(files);
    }

    private void assertPreserved(String... files) {
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getIngestFinishedAt()).isNull();
        assertThat(f.files.deleted).isEmpty();
        assertThat(f.files.content).containsKeys(files);
    }

    // ---- 확정 ----

    @Test
    void aStopWithoutANewFileIsDecidedSixtySecondsAfterItWasConfirmed() {
        stopped();
        f.ticks(5);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        f.tick();
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
    }

    /** 바로 끝난 방송도 미확정으로 남지 않고 수집과 설정 제거까지 끝난다. */
    @Test
    void aBroadcastThatEndsRightAfterTheStopStillFinishes() {
        f.completed(stopped(), "9");
        end();
        f.ticks(8);

        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.recordings.findOpen()).isEmpty();
    }

    /** 시간만 지난 것은 녹화가 멈췄다는 증거가 아니다. 멈추지 못한 동안 생긴 파일은 확정과 삭제에 쓰지 않는다. */
    @Test
    void timeAloneDecidesNothingWhileTheStopIsNotConfirmed() {
        f.media.stopResult = ControlResult.UNAVAILABLE;
        String file = stopped();
        f.ticks(20);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);

        String next = live("c1", f.clock.instant());
        f.media.stopResult = ControlResult.DONE;
        f.completed(next, "3");
        f.ticks(12);
        assertPreserved(file, next);
    }

    @Test
    void aLongOutageWithoutANewFileIsDecidedAfterTheRecovery() {
        f.media.stopResult = ControlResult.UNAVAILABLE;
        stopped();
        f.ticks(20);
        f.media.stopResult = ControlResult.DONE;
        f.ticks(7);

        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
    }

    /** 설정을 적용할 수 없는 방송도 송출이 끊긴 것을 확인하면 확정한다. */
    @Test
    void theEndOfPublishingAlsoConfirmsThatNothingIsWritten() {
        f.media.stopResult = ControlResult.FOREIGN;
        stopped();
        f.ticks(8);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        end();
        f.ticks(7);

        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
    }

    @Test
    void anUnreadableFolderPostponesTheDecision() {
        stopped();
        f.files.readable = false;
        f.ticks(10);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        f.files.readable = true;
        f.tick();
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));
    }

    // ---- 폴더 조회와 의도 저장, 확정 사이의 경합 ----

    /** 폴더 조회 → 새 파일 → 의도 저장 → 늦은 Hook. 시계가 정상이어도 생긴다. */
    @Test
    void aFileCreatedBetweenTheListingAndTheIntentIsKept() {
        live("c1", BOOT);
        f.files.usable = OptionalLong.of(1);
        String[] next = new String[1];
        int before = f.files.listings;
        f.files.onList = () -> {
            if (next[0] == null && f.files.listings == before + 2) { // 중지 직전의 조회가 끝난 뒤
                next[0] = f.writeFile(BOOT.plusSeconds(9), 10);
            }
        };
        f.tick();
        assertThat(next[0]).isNotNull();
        f.completed(next[0], "3");
        end();
        f.ticks(12);

        assertForcedButPreserved(next[0]);
    }

    /** Hook이 끝내 오지 않아도 확정하기 전의 폴더 조회가 찾는다. */
    @Test
    void aFileWithoutAHookIsFoundBeforeTheDecision() {
        stopped();
        String next = f.writeFile(BOOT.plusSeconds(11), 10);
        f.ticks(12);

        assertPreserved(next);
    }

    /** 확정 직전의 조회가 끝난 뒤 온 Hook이 먼저 등록되면 확정하지 않는다. */
    @Test
    void aHookBetweenTheLastListingAndTheDecisionPreventsIt() {
        stopped();
        f.ticks(5);
        String[] late = new String[1];
        int before = f.files.listings;
        f.files.onList = () -> {
            if (late[0] == null && f.files.listings == before + 2) { // 확정에 쓰는 조회가 끝난 뒤
                late[0] = f.writeFile(BOOT.plusSeconds(69), 10);
                f.created(late[0]);
            }
        };
        f.tick();
        assertThat(late[0]).isNotNull();
        f.completed(late[0], "3");
        f.ticks(10);

        assertPreserved(late[0]);
    }

    /** 확정한 뒤 MediaMTX가 재시작해 생긴 파일은 초과 파일이라 마감 뒤 지운다. */
    @Test
    void aFileAfterTheDecisionIsExcessAndDeleted() {
        String file = stopped();
        f.ticks(6);
        String extra = live("c2", f.clock.instant());
        f.completed(extra, "3");
        f.tick();

        assertThat(f.files.deleted).containsExactly(extra);
        assertThat(inclusionOf(file)).isEqualTo(Inclusion.INCLUDED);
    }

    // ---- 구간이 나뉘는 순간의 한도(RC-D036 (6)) ----

    /** 쓰는 중인 것을 본 파일이 닫히면서 시간 한도에 닿았다. 다음 파일은 아직 없다. */
    private void reachTheTimeLimitAtASplit() {
        String first = live("c1", BOOT);
        f.tick();
        f.completed(first, "600");
        f.tick();
        assertThat(f.recording().isStopRequested()).as("다음 파일이 곧 생긴다").isFalse();
    }

    /** 1시간 구간이 세 번 끝나는 때는 3시간 한도와 겹친다. 한 번 미뤄 다음 파일까지 등록한 뒤 멈춘다. */
    @Test
    void aTimeLimitAtASplitWaitsForTheNextFile() {
        reachTheTimeLimitAtASplit();
        String next = live("c1", f.clock.instant());
        f.clock.advance(Duration.ofSeconds(1));
        f.inspection.inspect();
        assertThat(f.recording().isStopRequested()).as("새 파일이 등록되면 바로 멈춘다").isTrue();
        f.ticks(7);
        assertThat(inclusionOf(next)).isEqualTo(Inclusion.INCLUDED);
    }

    @Test
    void aSizeLimitAtASplitWaitsForTheNextFile() {
        String first = live("c1", BOOT);
        f.tick();
        f.files.put(first, 1_000, f.clock.instant());
        f.completed(first, "10");
        f.tick();
        assertThat(f.recording().isStopRequested()).isFalse();

        String next = live("c1", f.clock.instant());
        f.ticks(8);
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.SIZE_LIMIT);
        assertThat(inclusionOf(next)).isEqualTo(Inclusion.INCLUDED);
    }

    /** 검사가 구간을 읽은 뒤 중지를 저장하기 전에 파일이 닫혔다. 옛 목록으로 "쓰는 중"이라고 보지 않는다. */
    @Test
    void aSplitDuringTheInspectionIsAlsoNoticed() {
        String first = live("c1", BOOT);
        f.tick();
        f.files.put(first, 1_000, f.clock.instant());
        f.files.onFind = () -> {
            f.files.onFind = () -> { };
            f.completed(first, "20");
        };
        f.tick();

        assertThat(f.segments().get(0).isClosed()).isTrue();
        assertThat(f.recording().isStopRequested()).isFalse();
    }

    /** 쓰는 중인 파일이 있으면 그 파일이 경계라 미룰 이유가 없다. */
    @Test
    void aLimitReachedInTheMiddleOfAFileIsNotDelayed() {
        stopped();
    }

    /** 송출이 끊겨 다음 파일이 생기지 않아도 다음 주기 검사에서 멈춘다. */
    @Test
    void theDelayHappensOnlyOnce() {
        reachTheTimeLimitAtASplit();
        f.tick();

        assertThat(f.recording().isStopRequested()).isTrue();
        assertThat(f.media.stopped).contains(PATH);
    }

    /** 이벤트가 검사를 자주 앞당겨도 처음 미룬 때부터 센다. */
    @Test
    void frequentInspectionsDoNotExtendTheDelay() {
        reachTheTimeLimitAtASplit();
        for (int i = 0; i < 5; i++) {
            f.clock.advance(Duration.ofSeconds(1));
            f.inspection.inspect();
        }

        assertThat(f.recording().isStopRequested()).isTrue();
    }

    /** 재시작한 Backend는 구간이 방금 나뉜 것을 본 적이 없다. 다시 미루지 않는다. */
    @Test
    void aRestartEndsTheDelay() {
        reachTheTimeLimitAtASplit();
        f.restart();
        f.inspection.tick();

        assertThat(f.recording().isStopRequested()).isTrue();
    }

    @Test
    void lowDiskEndsTheDelayAtOnce() {
        reachTheTimeLimitAtASplit();
        f.files.usable = OptionalLong.of(1);
        f.clock.advance(Duration.ofSeconds(1));
        f.inspection.tick();

        assertThat(f.recording().isStopRequested()).isTrue();
    }

    @Test
    void lowDiskDoesNotWaitForTheNextFile() {
        String first = live("c1", BOOT);
        f.tick();
        f.completed(first, "600");
        f.files.usable = OptionalLong.of(1);
        f.tick();

        assertThat(f.recording().isStopRequested()).isTrue();
    }

    // ---- MediaMTX 시계 역전 ----

    @Test
    void anExcessFileWithAnEarlierNameIsNotIncluded_clockBackBeforeTheStop() {
        String older = live("c1", BOOT.plusSeconds(600));
        f.completed(older, "5");
        String current = live("c2", BOOT);
        f.files.put(current, 1_000, f.clock.instant());
        f.ticks(8);
        String extra = live("c3", BOOT.plusSeconds(60));

        assertThat(inclusionOf(extra)).isEqualTo(Inclusion.EXCESS);
        assertThat(inclusionOf(older)).isEqualTo(Inclusion.INCLUDED);
        assertThat(inclusionOf(current)).isEqualTo(Inclusion.INCLUDED);
    }

    @Test
    void anExcessFileWithAnEarlierNameIsNotIncluded_clockBackAfterTheStop() {
        stopped();
        f.ticks(7);

        assertThat(inclusionOf(live("c2", BOOT.minusSeconds(60)))).isEqualTo(Inclusion.EXCESS);
    }

    // ---- Backend 시계 역전과 재시작 ----

    /** 마감 뒤 바뀐 파일은 Backend 시계가 뒤로 가도 다시 열려 수집이 끝난다. */
    @Test
    void aFileChangedAfterItsClosingIsReopenedEvenWhenTheClockWentBack() {
        String file = live("c1", BOOT);
        f.completed(file, "5");
        f.clock.jump(Duration.ofHours(-1));
        f.files.put(file, 20, f.clock.instant());
        end();
        f.ticks(6);

        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.segments().get(0).getSizeBytes()).isEqualTo(20);
    }

    private void stopWithoutReadingTheFolder() {
        f.files.readable = false;
        f.files.usable = OptionalLong.of(1);
        f.tick();
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        f.files.readable = true;
    }

    @Test
    void aFileRegisteredAfterTheStopKeepsTheBoundaryOpen_normalClock() {
        String first = live("c1", BOOT);
        stopWithoutReadingTheFolder();
        String second = live("c2", f.clock.instant().plusSeconds(1));
        f.ticks(10);

        assertPreserved(first, second);
    }

    @Test
    void aFileRegisteredAfterTheStopKeepsTheBoundaryOpen_backendClockBack() {
        String first = live("c1", BOOT);
        stopWithoutReadingTheFolder();
        f.clock.jump(Duration.ofMinutes(-10));
        String second = live("c2", BOOT.plusSeconds(30));
        f.ticks(10);

        assertPreserved(first, second);
    }

    @Test
    void aRejectedRecordingWithAFileStaysOpenWithoutFailing_backendClockBack() {
        f.files.readable = false;
        f.files.usable = OptionalLong.empty();
        f.ticks(3);
        f.media.paths.put(PATH, MediaPath.publishing("c1", f.clock.instant().plusSeconds(1), VideoCodec.H264));
        f.inspection.watch(BROADCAST);
        f.tick();
        assertThat(f.recording().isAdmitted()).isFalse();
        f.files.readable = true;
        f.clock.jump(Duration.ofMinutes(-10));
        String file = live("c1", BOOT.plusSeconds(41));
        f.ticks(10);

        assertPreserved(file);
    }

    /** 재시작하면 기다린 시간은 사라지지만 등록 순서는 DB에 남는다. */
    @Test
    void aRestartNeitherShortensTheWaitNorForgetsTheOrder() {
        stopped();
        f.ticks(5);
        f.restart();
        f.tick();
        assertThat(f.recording().getBoundaryState()).as("다시 확인하고 기다린다").isEqualTo(BoundaryState.UNDETERMINED);
        f.ticks(6);
        assertThat(f.recording().getBoundaryOrder()).isEqualTo(order(BOOT));

        f.restart();
        assertThat(inclusionOf(live("c2", BOOT.minusSeconds(60)))).isEqualTo(Inclusion.EXCESS);
    }

    @Test
    void aFileFromTheDowntimeIsKept() {
        String first = stopped();
        String missed = f.writeFile(BOOT.plusSeconds(11), 10);
        f.clock.advance(Duration.ofHours(2));
        f.restart();
        f.ticks(12);
        end();
        f.ticks(12);

        assertForcedButPreserved(first, missed);
    }
}
