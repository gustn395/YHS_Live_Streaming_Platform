package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class ReconnectPlanTest {

    /** 화면의 retryDelay(FE-D164 (1))와 같다: 1·2·4·8·16초, 이후 30초의 50~100%. */
    @Test
    void waitsLikeTheScreen() {
        assertThat(List.of(1, 2, 3, 4, 5, 6, 9).stream().map(n -> ReconnectPlan.delayMillis(n, 1)).toList())
                .containsExactly(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L);
        assertThat(ReconnectPlan.delayMillis(1, 0)).isEqualTo(500);
        assertThat(ReconnectPlan.delayMillis(6, 0)).isEqualTo(15_000);
    }

    /** 끊긴 것이 첫 실패다. 10번째 실패에서 멈추므로 다시 연결하는 시도는 최대 9번이다. */
    @Test
    void stopsAtTheTenthFailure() {
        assertThat(ReconnectPlan.stops(9)).isFalse();
        assertThat(ReconnectPlan.stops(10)).isTrue();
    }

    /** 복구하지 못한 연결도 분모에 들어간다. */
    @Test
    void countsEveryConnection() {
        ReconnectPlan.Summary summary = ReconnectPlan.summarize(List.of(
                new ReconnectPlan.Client(1, 700_000, 750_000, true), new ReconnectPlan.Client(3, 4_000_000, -1, false),
                new ReconnectPlan.Client(9, -1, -1, true), new ReconnectPlan.Client(1, 800_000, 820_000, null)));

        assertThat(summary.clients()).isEqualTo(4);
        assertThat(summary.firstAttemptPercent()).isEqualTo(50);
        assertThat(summary.connectedPercent()).isEqualTo(75);
        assertThat(summary.historyPercent()).isEqualTo(50);
        assertThat(summary.unrecovered()).isEqualTo(1);
        assertThat(summary.attempts()).isEqualTo(14);
        assertThat(summary.maxAttempts()).isEqualTo(9);
        assertThat(summary.allRecoveredMicros()).isEqualTo(-1);
    }

    /** 연결됐어도 회원 확인에 실패했으면 읽기 전용이라 보낼 수 없다(FE-D165 (4)). 비로그인(null)은 분모에 없고, 연결하지 못한 회원은 분모에 있다. */
    @Test
    void separatesMembersWhoCanSendFromConnections() {
        ReconnectPlan.Summary summary = ReconnectPlan.summarize(List.of(
                new ReconnectPlan.Client(1, 700_000, 750_000, true), new ReconnectPlan.Client(2, 4_000_000, 4_100_000, false),
                new ReconnectPlan.Client(9, -1, -1, true), new ReconnectPlan.Client(1, 1, 1, true),
                new ReconnectPlan.Client(1, 800_000, 820_000, null)));

        assertThat(summary.members()).isEqualTo(4);
        assertThat(summary.canSend()).isEqualTo(2);
        assertThat(summary.readOnlyMembers()).isEqualTo(1);
    }

    @Test
    void reportsWhenTheLastConnectionRecovered() {
        assertThat(ReconnectPlan.summarize(List.of(new ReconnectPlan.Client(1, 700_000, 750_000, null),
                new ReconnectPlan.Client(2, 2_000_000, 2_100_000, null))).allRecoveredMicros()).isEqualTo(2_100_000);
    }

    /** 실패 원인은 단계와 가장 안쪽 예외 이름으로 묶는다. */
    @Test
    void namesTheFailedStage() {
        assertThat(ReconnectPlan.failure("TCP·WebSocket", new java.util.concurrent.ExecutionException(
                new java.io.IOException(new ConnectException("refused"))))).isEqualTo("TCP·WebSocket: ConnectException");
        assertThat(ReconnectPlan.failure("SUBSCRIBE", new TimeoutException())).isEqualTo("SUBSCRIBE: TimeoutException");
        assertThat(ReconnectPlan.failure("STOMP CONNECT", new java.util.concurrent.ExecutionException(
                new IllegalStateException("close 1002")))).isEqualTo("STOMP CONNECT: close 1002");
        assertThat(ReconnectPlan.failure("회원 확인", new IllegalStateException("/me 응답 503"))).isEqualTo("회원 확인: /me 응답 503");
    }

    /** JDK 클라이언트는 연결 거부를 ConnectException ← ClosedChannelException으로 낸다. 연결된 뒤 끊긴 것과 섞지 않는다. */
    @Test
    void namesARefusedConnection() {
        Exception refused = new ConnectException();
        refused.initCause(new java.nio.channels.ClosedChannelException());
        assertThat(ReconnectPlan.failure("기록 복구", new java.util.concurrent.ExecutionException(refused)))
                .isEqualTo("기록 복구: 연결 거부");
        assertThat(ReconnectPlan.failure("기록 복구", new java.io.IOException(new java.nio.channels.ClosedChannelException())))
                .isEqualTo("기록 복구: ClosedChannelException");
    }
}
