package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.member.app.withdrawal.WithdrawalRepository;
import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadStore;
import com.yhs.livestreaming.recording.app.UploadStore.Publication;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;

/** 실제 회원 탈퇴와 다시보기의 공개·복구 반영이 겹칠 때(RC-T075, RC-D080 (8)). Storage 설정이 없어 업로드 스레드는 끼어들지 않는다. */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class RecordingWithdrawalRaceIntegrationTest {

    private static final Duration LONG = Duration.ofSeconds(10);
    private static final String ETAG = "e";

    @Autowired
    private UploadStore uploads;
    @Autowired
    private WithdrawalRepository withdrawals;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mockMvc;

    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final CountDownLatch release = new CountDownLatch(1);
    private ReplayFixtures data;
    private long owner;
    private long recordingId;

    @BeforeEach
    void publishedReplay() {
        data = new ReplayFixtures(jdbc);
        data.clean();
        owner = data.member("방송자", "ACTIVE");
        Instant ended = ReplayFixtures.NOW;
        recordingId = data.published(data.broadcast(owner, "방송", ended), owner, ended);
    }

    @AfterEach
    void cleanUp() {
        release.countDown();
        pool.shutdownNow();
        data.clean();
    }

    /** 공개 직전으로 되돌린 업로드 작업. */
    private UploadJob uploading() {
        jdbc.update("UPDATE recordings SET status = 'PROCESSED', published_at = NULL, broadcast_ended_at = NULL");
        jdbc.update("UPDATE recording_results SET object_key = NULL, object_etag = NULL");
        return uploads.findUploadable().get(0);
    }

    private void withdraw() {
        withdrawals.withWithdrawalLock(owner, LONG, locked -> {
            withdrawals.anonymize(owner, Instant.now());
            return null;
        });
    }

    /** 커밋하지 않은 채 {@link #release}를 기다리는 탈퇴. */
    private Future<Object> withdrawalInProgress() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        Future<Object> withdrawal = pool.submit(() -> withdrawals.withWithdrawalLock(owner, LONG, locked -> {
            withdrawals.anonymize(owner, Instant.now());
            holding.countDown();
            await(release);
            return null;
        }));
        assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
        return withdrawal;
    }

    /** 녹화 행 때문에 기다리는 동안 탈퇴를 커밋한 뒤의 결과. */
    private <T> T whileWaitingForTheRecording(Supplier<T> action) throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        Future<?> blocker = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.queryForList("SELECT id FROM recordings WHERE id = ? FOR UPDATE", recordingId);
            holding.countDown();
            await(release);
        }));
        assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
        Future<T> result = pool.submit(action::get);
        waitUntilALockWaits();
        withdraw();
        release.countDown();
        blocker.get(10, TimeUnit.SECONDS);
        return result.get(10, TimeUnit.SECONDS);
    }

    private void waitUntilALockWaits() throws InterruptedException {
        long until = System.nanoTime() + LONG.toNanos();
        while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                + "AND datname = current_database()", Long.class) == 0) {
            assertThat(System.nanoTime()).as("잠금 대기가 생기지 않았다").isLessThan(until);
            Thread.sleep(20);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void assertNotVisible() throws Exception {
        mockMvc.perform(get("/api/v1/recordings/" + recordingId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/recordings/" + recordingId + "/playback")).andExpect(status().isNotFound());
    }

    private String recordingStatus() {
        return jdbc.queryForObject("SELECT status FROM recordings WHERE id = ?", String.class, recordingId);
    }

    // ---- 업로드 ----

    /** 올려도 된다고 확인한 뒤 탈퇴했다. */
    @Test
    void aWithdrawalCommittedDuringTheUploadPreventsPublication() {
        UploadJob job = uploading();
        assertThat(uploads.isWanted(job)).isTrue();
        withdraw();
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.UNUSED);
        assertThat(recordingStatus()).isEqualTo("PROCESSED");
    }

    /** 자격은 녹화 행을 잠근 뒤에 읽는다. */
    @Test
    void publicationReadsTheOwnerAfterLockingTheRecording() throws Exception {
        UploadJob job = uploading();
        assertThat(whileWaitingForTheRecording(() -> uploads.publish(job, ETAG))).isEqualTo(Publication.UNUSED);
        assertThat(recordingStatus()).isEqualTo("PROCESSED");
    }

    /** 커밋 전의 탈퇴는 기다리지 않고 공개한다. 커밋되면 상태가 PUBLISHED여도 볼 수 없다. */
    @Test
    void aPublicationBeforeTheWithdrawalCommitsIsHiddenAfterwards() throws Exception {
        UploadJob job = uploading();
        Future<Object> withdrawal = withdrawalInProgress();
        assertThat(pool.submit(() -> uploads.publish(job, ETAG)).get(5, TimeUnit.SECONDS))
                .isEqualTo(Publication.PUBLISHED);
        mockMvc.perform(get("/api/v1/recordings/" + recordingId)).andExpect(status().isOk());

        release.countDown();
        withdrawal.get(10, TimeUnit.SECONDS);
        assertThat(recordingStatus()).isEqualTo("PUBLISHED");
        assertNotVisible();
    }

    // ---- 사라진 객체의 복구 ----

    @Test
    void aWithdrawalCommittedDuringTheRestorationRejectsTheObject() throws Exception {
        UploadJob job = uploads.findPublished().get(0);
        assertThat(uploads.isRestorable(job)).isTrue();
        assertThat(whileWaitingForTheRecording(() -> uploads.confirmRestored(job))).isFalse();
        assertThat(uploads.isRestorable(job)).isFalse();
        assertNotVisible();
    }

    /** 커밋 전이면 객체를 두지만, 커밋되면 볼 수 없고 다시 되살리지도 않는다. */
    @Test
    void aRestorationBeforeTheWithdrawalCommitsIsHiddenAfterwards() throws Exception {
        UploadJob job = uploads.findPublished().get(0);
        Future<Object> withdrawal = withdrawalInProgress();
        assertThat(pool.submit(() -> uploads.confirmRestored(job)).get(5, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        withdrawal.get(10, TimeUnit.SECONDS);
        assertNotVisible();
        assertThat(uploads.isRestorable(job)).isFalse();
    }
}
