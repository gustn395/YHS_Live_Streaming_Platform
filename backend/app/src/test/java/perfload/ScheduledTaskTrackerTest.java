package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.config.TaskExecutionOutcome;
import org.springframework.scheduling.config.TaskExecutionOutcome.Status;

/** 주기 작업 표기에서 작업 이름을 뽑는 규칙(RF-04 F28·F57 측정 보고서의 작업 구분). */
class ScheduledTaskTrackerTest {

    @Test
    void 람다_표기에서_선언_클래스_이름만_남긴다() {
        assertThat(ScheduledTaskTracker.key(
                "com.yhs.livestreaming.broadcast.in.BroadcastAutoEndScheduler$$Lambda/0x000001f0@6d1e7682"))
                .isEqualTo("BroadcastAutoEndScheduler");
        assertThat(ScheduledTaskTracker.key("com.yhs.livestreaming.chat.app.ChatPresenceService@1a2b"))
                .isEqualTo("ChatPresenceService");
    }

    private static TaskExecutionOutcome outcome(long millis, Status status) {
        return new TaskExecutionOutcome(Instant.ofEpochMilli(millis), status, null);
    }

    @Test
    void 끝을_보지_못하고_다음_실행이_시작되면_그_실행의_시작_지연은_만들지_않는다() {
        ScheduledTaskTracker.Track track = new ScheduledTaskTracker.Track(5_000);
        track.observe(outcome(0, Status.STARTED), Instant.ofEpochMilli(1));
        track.observe(outcome(0, Status.SUCCESS), Instant.ofEpochMilli(100));
        track.observe(outcome(5_200, Status.STARTED), Instant.ofEpochMilli(5_201));
        track.observe(outcome(10_400, Status.STARTED), Instant.ofEpochMilli(10_401));
        track.observe(outcome(10_400, Status.SUCCESS), Instant.ofEpochMilli(10_500));

        assertThat(track.lags()).containsExactly(100.0);
    }

    @Test
    void 숫자는_기본_로캘과_관계없이_점_소수점으로_쓴다() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            ScheduledTaskTracker.Track track = new ScheduledTaskTracker.Track(5_000);
            track.observe(outcome(0, Status.STARTED), Instant.ofEpochMilli(1));
            track.observe(outcome(0, Status.SUCCESS), Instant.ofEpochMilli(1_500));

            assertThat(ScheduledTaskTracker.describe("Job", track)).isEqualTo("Job=5000|1500.0|");
        } finally {
            Locale.setDefault(previous);
        }
    }
}
