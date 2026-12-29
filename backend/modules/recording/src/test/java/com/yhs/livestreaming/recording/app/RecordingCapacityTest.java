package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 다시보기 전체 용량에 따른 신규 녹화 제한(RC-T022, RC-D055). 기준은 1,000바이트다. */
class RecordingCapacityTest {

    private final RecordingFixture f = new RecordingFixture();

    private Recording startNew() {
        f.pass(Duration.ofSeconds(5));
        f.created(f.writeFile(f.mediaNow(), 10));
        return f.recording();
    }

    @Test
    void refusesANewRecordingAtTheThreshold() {
        f.fillStorageAndList();
        Recording recording = startNew();
        assertThat(recording.isAdmitted()).isFalse();
        assertThat(recording.getStopReason()).isEqualTo(StopReason.STORAGE_LIMIT);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    @Test
    void allowsANewRecordingJustBelowTheThreshold() {
        f.storedBytes = 999;
        f.capacity.check();
        assertThat(startNew().isAdmitted()).isTrue();
    }

    /** 이미 시작한 녹화는 막지 않는다. 그래서 기준은 절대 상한이 아니다. */
    @Test
    void neverStopsARunningRecording() {
        String file = f.writeFile(BOOT, 10);
        f.created(file);
        f.storedBytes = 5_000;
        f.media.paths.put(PATH, MediaPath.publishing("c1", BOOT, VideoCodec.H264));
        f.ticks(3);
        assertThat(f.recording().isStopRequested()).isFalse();
        assertThat(f.media.stopped).isEmpty();
    }

    @Test
    void aFileStartedBeforeTheLimitIsAnExistingRecording() {
        f.pass(Duration.ofSeconds(50));
        String file = f.writeFile(f.mediaNow(), 10);
        f.pass(Duration.ofSeconds(60));
        f.storedBytes = 1_000;
        f.capacity.check();
        f.created(file);
        assertThat(f.recording().isAdmitted()).isTrue();
    }

    @Test
    void liftsTheLimitAsSoonAsTheTotalIsBelowTheThreshold() {
        f.fillStorageAndList();
        f.storedBytes = 999;
        f.capacity.check();
        assertThat(startNew().isAdmitted()).isTrue();
    }

    /** 제한이 풀려도 이미 제한된 방송은 다시 녹화하지 않는다(RC-D026 (6)). */
    @Test
    void doesNotResumeARefusedBroadcast() {
        f.fillStorageAndList();
        startNew();
        f.storedBytes = 0;
        f.capacity.check();
        f.created(f.writeFile(f.mediaNow().plusSeconds(30), 10));
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    // ---- 디스크 제한과 독립 ----

    @Test
    void eitherLimitIsEnoughAndRecoveryOfOneDoesNotLiftTheOther() {
        f.fillStorageAndList();
        f.blockAndList(19_999_999_999L);
        f.storedBytes = 0;
        f.capacity.check();
        assertThat(startNew().getStopReason()).isEqualTo(StopReason.DISK_LOW);
    }

    @Test
    void diskRecoveryDoesNotLiftTheStorageLimit() {
        f.fillStorageAndList();
        f.blockAndList(19_999_999_999L);
        f.files.usable = OptionalLong.of(100_000_000_000L);
        for (int i = 0; i < 3; i++) {
            f.disk.check();
        }
        assertThat(startNew().getStopReason()).isEqualTo(StopReason.STORAGE_LIMIT);
    }

    /** 먼저 시작된 제한 뒤에 만든 파일이면, 나중 제한보다 앞서도 신규다. */
    @Test
    void aFileBetweenTwoLimitsIsRefusedByTheEarlierOne() {
        f.fillStorageAndList();
        f.pass(Duration.ofSeconds(60));
        String file = f.writeFile(f.mediaNow(), 10);
        f.block(19_999_999_999L);
        f.created(file);
        assertThat(f.recording().isAdmitted()).isFalse();
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.STORAGE_LIMIT);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    /** 디스크 제한의 파일 목록은 아직이어도 용량 제한만으로 담을 영상이 없음이 분명하다. */
    @Test
    void oneProvenLimitIsEnoughToSettleTheRecording() {
        f.fillStorageAndList();
        f.block(19_999_999_999L);
        Recording recording = startNew();
        assertThat(recording.getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(recording.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    // ---- 조회 횟수와 실패(④ 조건 2) ----

    @Test
    void asksForTheTotalOncePerInspectionRegardlessOfTheBroadcasts() {
        for (int i = 0; i < 5; i++) {
            f.broadcast(100 + i, "%032x".formatted(i + 1), BroadcastState.LIVE);
            f.created(f.writeFile("%032x".formatted(i + 1), BOOT, 10));
        }
        f.capacity.check();
        int before = f.capacityQueries;
        f.tick();
        assertThat(f.capacityQueries - before).isEqualTo(1);
        f.inspection.inspect();
        f.created(f.writeFile(f.mediaNow(), 10));
        assertThat(f.capacityQueries - before).as("이벤트 검사와 Hook은 마지막 판정을 쓴다").isEqualTo(1);
    }

    /** 첫 주기 검사보다 먼저 온 Hook은 그 자리에서 조회한다. */
    @Test
    void hookBeforeTheFirstInspectionAsksForTheTotal() {
        f.storedBytes = 1_000;
        assertThat(f.capacity.admissionBlock()).map(AdmissionBlock::reason).contains(StopReason.STORAGE_LIMIT);
    }

    /** 첫 검사 전의 Hook 조회가 늦게 끝나도 그 뒤에 시작한 조회의 판정을 되돌리지 않고, 주기 검사도 그 Hook을 기다리지 않는다. */
    @Test
    void aQueryThatFinishesLateDoesNotUndoANewerVerdict() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        AtomicInteger queries = new AtomicInteger();
        RecordingCapacityMonitor capacity = new RecordingCapacityMonitor(() -> {
            if (queries.getAndIncrement() > 0) {
                return 1_000;
            }
            asked.countDown();
            await(answer);
            return 0;
        }, 1_000, f.files, () -> 0);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> hook = pool.submit(capacity::admissionBlock);
            assertThat(asked.await(10, TimeUnit.SECONDS)).isTrue();
            pool.submit(capacity::check).get(10, TimeUnit.SECONDS);
            answer.countDown();
            hook.get(10, TimeUnit.SECONDS);
        } finally {
            answer.countDown();
            pool.shutdownNow();
        }
        assertThat(capacity.admissionBlock()).map(AdmissionBlock::reason).contains(StopReason.STORAGE_LIMIT);
    }

    /** 판정이 한 번이라도 있으면 주기 검사의 조회가 느려도 Hook은 마지막 판정을 바로 쓴다. */
    @Test
    void aSlowPeriodicQueryDoesNotHoldHooks() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        AtomicInteger queries = new AtomicInteger();
        RecordingCapacityMonitor capacity = new RecordingCapacityMonitor(() -> {
            if (queries.getAndIncrement() > 0) {
                asked.countDown();
                await(answer);
            }
            return 1_000;
        }, 1_000, f.files, () -> 0);
        capacity.check();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            pool.submit(capacity::check);
            assertThat(asked.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(pool.submit(capacity::admissionBlock).get(10, TimeUnit.SECONDS)).isPresent();
        } finally {
            answer.countDown();
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aFailedQueryKeepsTheLastVerdict() {
        f.fillStorageAndList();
        f.capacityFails = true;
        f.capacity.check();
        assertThat(startNew().getStopReason()).isEqualTo(StopReason.STORAGE_LIMIT);

        RecordingFixture free = new RecordingFixture();
        free.capacity.check();
        free.capacityFails = true;
        free.capacity.check();
        assertThat(free.capacity.admissionBlock()).isEmpty();
    }

    /** 조회에 실패해도 기존 녹화의 디스크 보호와 한도 검사는 계속한다. */
    @Test
    void aFailedQueryDoesNotStopTheProtectionOfRunningRecordings() {
        f.capacityFails = true;
        f.created(f.writeFile(BOOT, 10));
        f.media.paths.put(PATH, MediaPath.publishing("c1", BOOT, VideoCodec.H264));
        f.files.usable = OptionalLong.of(1);
        f.tick();
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(f.media.stopped).contains(PATH);
    }

    // ---- 폴더를 읽지 못할 때 ----

    @Test
    void stopsANewBroadcastWhoseFolderCannotBeReadWithoutSettlingIt() {
        f.fillStorageAndList();
        f.pass(Duration.ofSeconds(10));
        f.files.readable = false;
        f.media.paths.put(PATH, MediaPath.publishing("c1", f.mediaNow(), VideoCodec.H264));
        f.tick();
        assertThat(f.recording().getStopReason()).isEqualTo(StopReason.STORAGE_LIMIT);
        assertThat(f.recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(f.media.stopped).contains(PATH);
    }
}
