package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.chat.in.websocket.ChatLimitWarnings.Reason;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** CH-T051 (7): 제한 로그는 사유와 억제 건수만 남기고 사유별 60초에 한 번이다(CH-D055 (9)). */
@ExtendWith(OutputCaptureExtension.class)
class ChatLimitWarningsTest {

    private static final Instant START = Instant.parse("2026-12-16T10:00:00Z");

    private final Clock clock = mock(Clock.class);
    private final ChatLimitWarnings warnings = new ChatLimitWarnings(clock);

    @Test
    void repeatedWarningsAreSuppressedPerReason(CapturedOutput output) {
        given(clock.instant()).willReturn(START);
        for (int i = 0; i < 1000; i++) {
            warnings.warn(Reason.CONNECTION_LIMIT);
        }
        warnings.warn(Reason.SUBSCRIPTION_LIMIT);
        assertThat(lines(output, "CONNECTION_LIMIT")).isEqualTo(1);
        assertThat(lines(output, "SUBSCRIPTION_LIMIT")).isEqualTo(1);

        given(clock.instant()).willReturn(START.plusSeconds(59));
        warnings.warn(Reason.CONNECTION_LIMIT);
        assertThat(lines(output, "CONNECTION_LIMIT")).isEqualTo(1);

        given(clock.instant()).willReturn(START.plusSeconds(60));
        warnings.warn(Reason.CONNECTION_LIMIT);
        assertThat(lines(output, "CONNECTION_LIMIT")).isEqualTo(2);
        assertThat(output.getAll()).contains("1000건"); // 999번 + 59초 때 1번
    }

    @Test
    void messageHasOnlyTheReasonAndTheSuppressedCount(CapturedOutput output) { // IP·쿠키·토큰·세션 ID가 들어갈 자리가 없다
        given(clock.instant()).willReturn(START);
        for (Reason reason : Reason.values()) {
            warnings.warn(reason);

            assertThat(output.getAll().lines().filter(line -> line.contains(reason.name())))
                    .singleElement().asString()
                    .endsWith(": 채팅 WebSocket 자원 제한(사유=" + reason + ", 직전 창 억제 0건)");
        }
    }

    private static long lines(CapturedOutput output, String text) {
        return output.getAll().lines().filter(line -> line.contains(text)).count();
    }
}
