package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.LoadRun.Spec;
import java.util.List;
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

    /** 자리 0~97은 시작했다. 98은 새 메시지, 99는 0번의 재전송이고 둘 다 보내기를 기다린다. */
    private void leaveNewSend98AndRetry99Waiting() {
        run.enterOverload();
        for (int slot = 0; slot < 99; slot++) {
            run.claimNew(slot);
        }
        deliver(0);
        assertThat(run.claimRetry(99)).isZero();
        for (int slot = 0; slot < 98; slot++) {
            run.started(slot, 1 + slot);
        }
    }

    @Test
    void onlyStartedNewSendsAndRetriesAreCounted() {
        leaveNewSend98AndRetry99Waiting();

        OverloadRun.Starts kept = run.fixStarts(new boolean[] {false});

        assertThat(kept.newSends()[97]).isTrue();
        assertThat(kept.newSends()[98]).isFalse();
        assertThat(kept.retries()).isZero();
        assertThat(kept.notStarted()).isEqualTo(2);
        assertThat(kept.notStartedOnKept()).isEqualTo(2);
        assertThat(run.fixStarts(new boolean[] {true}).notStartedOnKept()).isZero();

        run.started(99, 1_000);
        assertThat(run.fixStarts(new boolean[] {false}).retries()).isEqualTo(1);
    }

    @Test
    void noticesOfSendsStartedAfterTheEvidenceWasFixedAreNotCounted() {
        leaveNewSend98AndRetry99Waiting();
        OverloadRun.Starts fixed = run.fixStarts(new boolean[] {false});

        run.started(98, 1_000);
        run.started(99, 1_001);
        error("CHAT_SEND_BUSY", run.idOf(98));
        error("CHAT_SEND_BUSY", run.idOf(0)); // 0번의 재전송에 대한 거부
        error("COMMON_TOO_MANY_REQUESTS", run.idOf(98));
        error("CHAT_SEND_BUSY", run.idOf(1)); // 확정 전에 시작한 SEND의 늦은 통지는 센다

        assertThat(fixed.newSends()[98]).isFalse();
        assertThat(run.rejectedNew(98)).isFalse();
        assertThat(run.rejectedNew(1)).isTrue();
        assertThat(run.errorCounts()).containsExactly(1, 0, 0, 0, 0, 0);
    }

    @Test
    void deliveriesOfSendsStartedAfterTheEvidenceWasFixedAreNotCounted() {
        leaveNewSend98AndRetry99Waiting();
        run.fixStarts(new boolean[] {false});
        long received = run.receivedCount();

        run.started(98, 1_000);
        deliver(98);
        assertThat(run.receivedCount()).isEqualTo(received);

        run.started(99, 1_001); // 늦은 재전송이 있어도 원래 메시지의 전달은 센다
        deliver(1);
        deliver(0);
        assertThat(run.receivedCount()).isEqualTo(received + 2);
    }

    @Test
    void recoverySendsStayWithinTheMemberLimitAndKeepTenPerSecondWithEnoughSenders() { // CH-D025: 1초 2건·10초 10건
        for (int senders : new int[] {1, 2, 5, 9, 12, 20, 100}) {
            long interval = OverloadRun.recoveryIntervalNanos(senders);
            long[] times = new long[20];
            for (int i = 0; i < times.length; i++) {
                times[i] = 1 + i * interval;
            }
            assertThat(RetryPlan.withinSendLimit(times, senders)).as("회원 %d명", senders).isTrue();
        }
        assertThat(OverloadRun.recoveryIntervalNanos(12)).isEqualTo(100_000_000L);
        assertThat(OverloadRun.recoveryIntervalNanos(100)).isEqualTo(100_000_000L);
    }

    @Test
    void connectionsClosedAfterTheEvidenceWasFixedAreStillReconnected() {
        OverloadRun three = new OverloadRun(new Spec(3, 10, 0, 1, 10, 2));
        List<StompConnection> connections = List.of(new StompConnection(0, three), new StompConnection(1, three),
                new StompConnection(2, three));
        three.enterOverload();
        three.failure(connections.get(0), true, "close 4500");
        boolean[] lost = three.lostConnections();
        three.fixStarts(lost);
        three.failure(connections.get(2), true, "close 4500"); // 확정 뒤, 복구 전에 끊겼다

        assertThat(three.enterRecovery(connections)).containsExactly(true, false, true);
    }

    @Test
    void closesDuringRecoveryAreFailuresAndAreNotReconnected() {
        OverloadRun three = new OverloadRun(new Spec(3, 10, 0, 1, 10, 2));
        List<StompConnection> connections = List.of(new StompConnection(0, three), new StompConnection(1, three),
                new StompConnection(2, three));
        three.enterOverload();
        three.failure(connections.get(0), true, "close 4500");
        three.enterRecovery(connections);

        three.failure(connections.get(0), true, "close 4500"); // 명단에 넣은 연결의 늦은 알림은 다시 세지 않는다
        assertThat(three.recoveryProblems()).isZero();
        three.failure(connections.get(1), true, "close 1006"); // 명단을 만든 뒤 끊겼다
        three.failure(new StompConnection(0, three), true, "close 1006"); // 다시 연 연결이 끊겼다
        three.failure(connections.get(2), false, "ERROR");

        assertThat(three.recoveryProblems()).isEqualTo(3);
        assertThat(three.enterRecovery(connections)).containsExactly(true, false, false);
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
