package com.yhs.livestreaming.recording.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.recording.app.HookResult;
import com.yhs.livestreaming.recording.app.RecordingIngestService;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 새 파일을 받으면 다음 주기를 기다리지 않고 코덱을 확인한다(RC-D032 (1)). 응답 코드는 app의 Hook 통합 테스트가 본다. */
class RecordingHookControllerTest {

    private final RecordingIngestService ingest = mock(RecordingIngestService.class);
    private final CountDownLatch inspected = new CountDownLatch(1);
    private final RecordingInspectionRunner runner =
            new RecordingInspectionRunner(() -> { }, inspected::countDown, Duration.ofHours(1));

    @BeforeEach
    void start() {
        runner.start();
    }

    @AfterEach
    void stop() {
        runner.stop();
    }

    private RecordingHookController controller(boolean inspectionEnabled) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (inspectionEnabled) {
            beans.addBean("runner", runner);
        }
        return new RecordingHookController(ingest, beans.getBeanProvider(RecordingInspectionRunner.class));
    }

    @Test
    void newFileWakesTheInspection() throws Exception {
        when(ingest.segmentCreated(any(), any())).thenReturn(HookResult.HANDLED);

        controller(true).receive("create", "p", "s", null);

        assertThat(inspected.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void refusedHookDoesNotWakeTheInspection() throws Exception {
        when(ingest.segmentCreated(any(), any())).thenReturn(HookResult.INVALID);

        controller(true).receive("create", "p", "s", null);

        assertThat(inspected.await(300, TimeUnit.MILLISECONDS)).isFalse();
    }

    @Test
    void answersNormallyWhenTheInspectionIsOff() {
        when(ingest.segmentCreated(any(), any())).thenReturn(HookResult.HANDLED);

        assertThat(controller(false).receive("create", "p", "s", null).getStatusCode().value()).isEqualTo(204);
    }
}
