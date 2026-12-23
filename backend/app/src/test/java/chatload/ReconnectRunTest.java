package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chatload.Rf08Main.Report;
import java.lang.reflect.Proxy;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ReconnectRunTest {

    private final ReconnectRun run = new ReconnectRun();
    private final Report report = new Report();
    private final WebSocket socket = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[] {WebSocket.class}, (proxy, method, arguments) -> null);
    private Thread worker;

    /** 복구를 마치고 끊기기를 기다리는 작업자. 살아 있는 동안 끊기면 연결과 결과를 지운다. */
    private ReconnectRun.Client recovered(Workers workers) {
        ReconnectRun.Client client = new ReconnectRun.Client();
        client.connection = new StompConnection(0, run);
        client.connection.socket = socket;
        client.lost = new CountDownLatch(1);
        client.result = new ReconnectPlan.Client(1, 10, 20, true);
        run.clients[0] = client;
        worker = workers.start("reconnect-test", () -> {
            client.lost.await();
            client.connection = null;
            client.result = new ReconnectPlan.Client(1, -1, -1, false);
        });
        return client;
    }

    /** 작업자가 중단 신호를 받은 뒤에 쓰는 마지막 상태까지 끝난 다음에 집계한다. */
    @Test
    void aggregatesOnlyAfterEveryWorkerEnded() throws Exception {
        CountDownLatch stopping = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> state = new AtomicReference<>("중간");
        List<String> aggregated = Collections.synchronizedList(new ArrayList<>());
        try (Workers workers = new Workers(10_000)) {
            workers.start("reconnect-test", () -> {
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException stopped) {
                    stopping.countDown();
                    release.await();
                    state.set("마지막");
                }
            });
            FutureTask<Void> aggregating = new FutureTask<>(() -> {
                run.aggregate(report, workers, () -> aggregated.add(state.get()));
                return null;
            });
            new Thread(aggregating, "reconnect-test-aggregate").start();
            try {
                assertThat(stopping.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(aggregated).as("작업자가 아직 끝나지 않았다").isEmpty();
            } finally {
                release.countDown();
            }
            aggregating.get(5, TimeUnit.SECONDS);
        }
        assertThat(aggregated).containsExactly("마지막");
        assertThat(report.problems()).isEmpty();
    }

    /** 끝나지 않은 작업자가 있으면 상태가 더 바뀔 수 있으므로 집계하지 않고 실패로 적는다. */
    @Test
    void doesNotAggregateWhileAWorkerIsStillRunning() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        List<String> aggregated = new ArrayList<>();
        try (Workers workers = new Workers(100)) {
            workers.start("reconnect-test", () -> {
                while (never.getCount() > 0) {
                    try {
                        never.await();
                    } catch (InterruptedException ignored) {
                        // 일부러 무시한다
                    }
                }
            });
            run.aggregate(report, workers, () -> aggregated.add("집계"));
        } finally {
            never.countDown();
        }
        assertThat(aggregated).isEmpty();
        assertThat(report.problems()).containsExactly("정리되지 않은 작업 스레드 1개");
    }

    /** 작업자를 멈춰도 복구 결과는 그대로이고, 연결은 집계가 끝날 때까지 메시지를 받는다. */
    @Test
    void recoveredConnectionsKeepReceivingDuringAggregation() throws Exception {
        try (Workers workers = new Workers(5_000)) {
            ReconnectRun.Client client = recovered(workers);
            StompConnection connection = client.connection;
            run.aggregate(report, workers, () -> {
                assertThat(client.connection).isSameAs(connection);
                assertThat(connection.isOpen()).isTrue();
                connection.onText(socket, "MESSAGE\n\n{\"messageId\":7}\0", true);
            });
            assertThat(run.received.get(connection)).containsExactly(7L);
            assertThat(client.result.historyMicros()).isEqualTo(20);
        }
        assertThat(report.problems()).isEmpty();
    }

    /** 집계하는 동안 끊기면 결과를 바꾸지 않고 실패로 적는다. */
    @Test
    void connectionLostDuringAggregationIsAProblem() throws Exception {
        try (Workers workers = new Workers(5_000)) {
            ReconnectRun.Client client = recovered(workers);
            run.aggregate(report, workers, () -> {
                client.connection.onClose(null, 1006, "");
                worker.join(5_000); // 작업자가 살아 있으면 여기서 결과를 지운다
                assertThat(client.result.receiptMicros()).isEqualTo(10);
            });
        }
        assertThat(report.problems()).containsExactly("집계가 끝났을 때 끊겨 있는 연결 1개");
    }

    /** 중단을 단계 실패로 삼키면 정리할 때 스레드가 다음 단계로 넘어가 끝나지 않는다. */
    @Test
    void interruptionIsNotAStepFailure() throws Exception {
        assertThat(run.<Boolean>orRecord("회원 확인", false, () -> {
            throw new java.io.IOException();
        })).isFalse();
        assertThatThrownBy(() -> run.orRecord("회원 확인", false, () -> {
            throw new InterruptedException();
        })).isInstanceOf(InterruptedException.class);
    }
}
