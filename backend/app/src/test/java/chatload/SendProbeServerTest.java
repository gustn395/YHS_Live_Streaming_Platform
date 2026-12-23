package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.SendTrace.Row;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 실제 서버에서 새 메시지와 재전송의 SEND 기록이 남고, 같은 회원의 두 연결로 보낼 수 있는지 본다. */
class SendProbeServerTest {

    private static final Path LOGS = Path.of("build", "chatload", "probe-test");

    @Test
    void recordsANewMessageAndItsRetryFromAnotherConnectionOfTheSameMember() throws Exception {
        AtomicInteger received = new AtomicInteger();
        StompConnection.Listener listener = new StompConnection.Listener() {
            @Override
            public void message(StompConnection connection, CharSequence frame, long nanos) {
                received.incrementAndGet();
            }

            @Override
            public void failure(StompConnection connection, boolean disconnected, String detail) {
                throw new AssertionError(detail);
            }
        };
        try (LoadEnvironment environment = new LoadEnvironment();
                LoadSession session = new LoadSession(environment, 0, 1, LOGS.resolve("server.log"),
                        SendProbe.OPTION)) {
            long broadcast = environment.liveBroadcast(session.owner);
            String topic = "/topic/chat/" + broadcast;
            StompConnection first = session.openAs(0, 0, listener, c -> c.subscribeConfirmed("t", topic));
            StompConnection second = session.openAs(0, 1, listener, c -> c.subscribeConfirmed("t", topic));
            session.server.command("trace-reset");
            String body = LoadRun.body(UUID.randomUUID(), "[m-0]");
            first.chat(broadcast, body, nanos -> { });
            await(session, 1);
            second.chat(broadcast, body, nanos -> { });
            await(session, 2);
            Path file = LOGS.resolve("trace.csv").toAbsolutePath();
            session.server.command("trace " + file);

            List<Row> rows = Files.readAllLines(file).stream().skip(1).map(Row::parse).toList();
            assertThat(rows).extracting(Row::result).containsExactly("SENT", "DUPLICATE");
            assertThat(rows.get(0).id()).isEqualTo(rows.get(1).id());
            assertThat(rows.get(0).relockMicros()).isNotNegative();
            assertThat(rows.get(1).relockMicros()).isEqualTo(-1);
            assertThat(rows.get(1).statements()).isPositive().isLessThan(rows.get(0).statements());
            assertThat(received).as("구독 두 개에 새 메시지만 한 번씩").hasValue(2);
        }
    }

    private static void await(LoadSession session, int count) throws Exception {
        for (int i = 0; i < 100 && !session.server.command("trace-count").equals(String.valueOf(count)); i++) {
            Thread.sleep(50);
        }
        assertThat(session.server.command("trace-count")).isEqualTo(String.valueOf(count));
        Thread.sleep(200); // 커밋 뒤 전파가 구독자에게 닿을 시간
    }
}
