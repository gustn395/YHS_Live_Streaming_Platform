package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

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
}
