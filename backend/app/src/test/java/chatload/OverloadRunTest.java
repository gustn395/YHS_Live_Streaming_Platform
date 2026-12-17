package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.LoadRun.Spec;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 과부하 측정의 거부·재전송 분류. 회원 1명, 초당 10건, 10초. */
class OverloadRunTest {

    private final OverloadRun run = new OverloadRun(new Spec(1, 10, 0, 1, 10, 2));
    private final StompConnection sender = new StompConnection(0, run);

    private void deliver(int message) {
        run.message(sender, "MESSAGE\n\n{\"type\":\"CHAT_MESSAGE\",\"data\":{\"messageId\":" + (1_000 + message)
                + ",\"content\":\"[m-" + message + "] x\"}}\0", System.nanoTime());
    }

    private void error(String code, UUID id) {
        run.message(sender, "MESSAGE\ndestination:/user/queue/errors\n\n{\"code\":\"" + code
                + "\",\"clientMessageId\":" + (id == null ? "null" : "\"" + id + "\"") + "}\0", System.nanoTime());
    }

    @Test
    void retryUsesOnlyStoredMessagesOnceEach() {
        run.claimNew(0);
        run.claimNew(1);
        assertThat(run.claimRetry(2)).isEqualTo(-1); // 아직 저장이 확인되지 않았다

        deliver(0);
        assertThat(run.claimRetry(2)).isZero();
        assertThat(run.claimRetry(3)).isEqualTo(-1);
        deliver(1);
        assertThat(run.claimRetry(3)).isEqualTo(1);
    }

    @Test
    void busyForARetryIsNotARejectionOfTheStoredMessage() {
        run.enterOverload();
        run.claimNew(0);
        run.claimNew(1);
        deliver(0);
        run.claimRetry(2);

        error("CHAT_SEND_BUSY", run.idOf(0));
        error("CHAT_SEND_BUSY", run.idOf(1));

        assertThat(run.rejectedNew(0)).isFalse();
        assertThat(run.rejectedNew(1)).isTrue();
        assertThat(run.errorCounts()).containsExactly(1, 1, 0, 0, 0, 0);
    }

    @Test
    void otherCodesAndUnknownMessagesAreNotPolicyRejections() {
        run.enterOverload();
        run.claimNew(0);

        error("COMMON_TOO_MANY_REQUESTS", run.idOf(0));
        error("CHAT_SEND_BUSY", null);
        error("CHAT_SEND_BUSY", UUID.randomUUID());

        assertThat(run.rejectedNew(0)).isFalse();
        assertThat(run.errorCounts()).containsExactly(0, 0, 1, 2, 0, 0);
    }

    @Test
    void connectionLostDuringWarmupIsNotTreatedAsKept() { // 유지된 연결의 누락으로 세면 판정 불가가 실패로 바뀐다
        run.failure(sender, true, "close 4500");
        run.enterOverload();

        assertThat(run.lostConnections()).containsExactly(true);
        assertThat(run.errorCounts()).containsExactly(0, 0, 0, 0, 1, 0);
    }

    @Test
    void connectionsNotTriedAfterRepeatedFailuresAreNotCountedAsReconnected() throws Exception {
        boolean[] lost = new boolean[10];
        java.util.Arrays.fill(lost, true);

        OverloadRun.Reconnects failing = run.reconnect(lost, index -> {
            throw new java.io.IOException("거부");
        });
        OverloadRun.Reconnects working = run.reconnect(lost, index -> { });

        assertThat(failing).isEqualTo(new OverloadRun.Reconnects(0, 5));
        assertThat(working).isEqualTo(new OverloadRun.Reconnects(10, 0));
    }
}
