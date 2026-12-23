package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ReconnectRunTest {

    /** 중단을 단계 실패로 삼키면 정리할 때 스레드가 다음 단계로 넘어가 끝나지 않는다. */
    @Test
    void interruptionIsNotAStepFailure() throws Exception {
        ReconnectRun run = new ReconnectRun();
        assertThat(run.<Boolean>orRecord("회원 확인", false, () -> {
            throw new java.io.IOException();
        })).isFalse();
        assertThatThrownBy(() -> run.orRecord("회원 확인", false, () -> {
            throw new InterruptedException();
        })).isInstanceOf(InterruptedException.class);
    }
}
