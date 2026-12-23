package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.net.http.WebSocket;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** 수신 집계의 마감과 워밍업 완료 판정. 방송 20개 중 0번에 집중하므로 메시지마다 연결 0·20·40·60·80이 받는다. */
class SendRunTest {

    private final SendRun run = new SendRun(SendPlan.Shape.FOCUS, true, 1, 1, 0);
    private final StompConnection connection = new StompConnection(0, run);

    private static String frame(String marker) {
        return "MESSAGE\n\n{\"content\":\"" + marker + " 본문\"}";
    }

    private static WebSocket socket() {
        return (WebSocket) Proxy.newProxyInstance(SendRunTest.class.getClassLoader(), new Class<?>[] {WebSocket.class},
                (proxy, method, arguments) -> null);
    }

    @Test
    void framesAfterTheDeadlineChangeNothing() throws Exception {
        run.message(connection, frame("[m-0]"), System.nanoTime());
        run.collect(List.of(connection));
        run.message(connection, frame("[m-0]"), System.nanoTime());
        run.message(connection, frame("[m-1]"), System.nanoTime());
        run.failure(connection, true, "늦은 끊김");

        assertThat(run.latencies).hasSize(1);
        assertThat(run.measured.tally().duplicated()).isZero();
        assertThat(run.measured.tally().missing()).as("80건 x 5명 중 하나만 받았다").isEqualTo(399);
        assertThat(run.failures).isEmpty();
    }

    /** 마감 전에 시작한 콜백은 끝날 때까지 기다려 센다. 마감 뒤에 시작한 콜백은 세지 않는다. */
    @Test
    void waitsForTheCallbackThatStartedBeforeTheDeadline() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        StompConnection slow = new StompConnection(0, new StompConnection.Listener() {
            @Override
            public void message(StompConnection from, CharSequence frame, long nanos) {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException stopped) {
                    throw new IllegalStateException(stopped);
                }
                run.message(from, frame, nanos);
            }

            @Override
            public void failure(StompConnection from, boolean disconnected, String detail) {
            }
        });
        Thread receiving = new Thread(() -> slow.onText(socket(), frame("[m-0]"), true));
        receiving.start();
        started.await();
        Thread collecting = new Thread(() -> {
            try {
                run.collect(List.of(slow));
            } catch (InterruptedException stopped) {
                throw new IllegalStateException(stopped);
            }
        });
        collecting.start();
        collecting.join(200);
        assertThat(collecting.isAlive()).as("처리 중인 콜백을 기다린다").isTrue();

        release.countDown();
        collecting.join(5_000);
        receiving.join(5_000);
        assertThat(collecting.isAlive()).isFalse();
        assertThat(run.latencies).hasSize(1);
        slow.onText(socket(), frame("[m-0]"), true);
        assertThat(run.latencies).hasSize(1);
        assertThat(run.measured.tally().duplicated()).isZero();
    }

    private void warmupDelivered(int messages) {
        for (int message = 0; message < messages; message++) {
            for (int index = 0; index < 100; index += 20) {
                run.message(new StompConnection(index, run), frame("[w-" + message + "]"), System.nanoTime());
            }
        }
    }

    @Test
    void warmupEndsWhenEveryMessageIsDeliveredAndTraced() throws Exception {
        warmupDelivered(80);
        long[] traced = {78};

        assertThat(run.warmupProblem(() -> ++traced[0], 5_000)).isNull();
        assertThat(traced[0]).as("서버 처리 기록이 모두 남을 때까지 기다린다").isEqualTo(80);
        assertThat(run.latencies).as("워밍업은 본 측정 표본이 아니다").isEmpty();
        assertThat(run.measured.tally().unexpected()).isZero();
    }

    @Test
    void warmupThatIsNotDeliveredOrTracedIsAProblem() throws Exception {
        warmupDelivered(79);
        assertThat(run.warmupProblem(null, 50)).contains("전달 누락 5건");
        warmupDelivered(80);
        assertThat(run.warmupProblem(() -> 79L, 50)).contains("전달 중복 395건");
        SendRun other = new SendRun(SendPlan.Shape.FOCUS, true, 0, 1, 0);
        assertThat(other.warmupProblem(() -> 1L, 50)).contains("서버 처리 기록 1건");
    }

    @Test
    void rejectedWarmupIsAProblem() throws Exception {
        warmupDelivered(80);
        run.message(connection, "MESSAGE\n\n{\"code\":\"CHAT_SEND_BUSY\"}", System.nanoTime());

        assertThat(run.warmupProblem(() -> 80L, 50)).contains("CHAT_SEND_BUSY");
    }
}
