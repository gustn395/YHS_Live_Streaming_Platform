package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;

class LimitClosesTest {

    private final LimitCloses closes = new LimitCloses();

    /** 문구가 바뀌면 근거를 읽지 못하므로, 실제 Spring 세션이 만든 문구로 확인한다. */
    private static String springReason(int sendTimeLimit, int bufferLimit) throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        WebSocketSession socket = (WebSocketSession) Proxy.newProxyInstance(LimitClosesTest.class.getClassLoader(),
                new Class<?>[] {WebSocketSession.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getId" -> "session-1";
                    case "isOpen" -> true;
                    case "sendMessage" -> {
                        writing.countDown();
                        release.await(10, TimeUnit.SECONDS);
                        yield null;
                    }
                    default -> null;
                });
        ConcurrentWebSocketSessionDecorator session = new ConcurrentWebSocketSessionDecorator(socket, sendTimeLimit,
                bufferLimit);
        Thread slow = new Thread(() -> {
            try {
                session.sendMessage(new TextMessage("first"));
            } catch (IOException ignored) {
                // 대역은 예외를 던지지 않는다
            }
        });
        slow.start();
        try {
            assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(20); // 전송 시간 한도(1ms)를 넘긴다
            session.sendMessage(new TextMessage("0123456789"));
            throw new AssertionError("한도를 넘지 않았다");
        } catch (SessionLimitExceededException exceeded) {
            return exceeded.getMessage();
        } finally {
            release.countDown();
            slow.join(10_000);
        }
    }

    @Test
    void readsTheConnectionAndReasonFromTheServerLog() throws Exception {
        closes.connected("session-1", 7);
        closes.connected("session-2", 8);

        closes.logged("Terminating 'X[id=session-1]': " + springReason(10_000, 5));
        assertThat(closes.byConnection()).containsOnly(java.util.Map.entry(7, "buffer"));

        closes.logged(springReason(1, 1_000).replace("session-1", "session-2"));
        assertThat(closes.byConnection()).hasSize(2).containsEntry(8, "time");
    }

    @Test
    void otherLogsAndUnknownSessionsAreNotEvidence() {
        closes.connected("session-1", 7);
        closes.logged("Terminating session 'session-1'");
        closes.logged("Buffer size 10 bytes for session 'unknown' exceeds the allowed limit 5");
        assertThat(closes.byConnection()).isEmpty();
    }
}
