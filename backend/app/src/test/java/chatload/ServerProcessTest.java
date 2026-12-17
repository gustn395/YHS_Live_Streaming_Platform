package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 준비가 실패한 서버 프로세스와 연결이 남지 않는지 본다. */
class ServerProcessTest {

    private static final Path LOGS = Path.of("build", "chatload", "process-test");

    private final LoadEnvironment environment = new LoadEnvironment();

    @AfterEach
    void stop() {
        environment.close();
    }

    @Test
    void interruptedStartLeavesNoServerProcess() {
        List<ProcessHandle> before = ProcessHandle.current().children().toList();
        Thread.currentThread().interrupt();

        assertThatThrownBy(() -> ServerProcess.start(environment, 0, "512m", LOGS.resolve("interrupted.log")))
                .isInstanceOf(IllegalStateException.class).hasCauseInstanceOf(InterruptedException.class);

        assertThat(Thread.interrupted()).isTrue();
        assertThat(ProcessHandle.current().children().filter(child -> !before.contains(child)
                && child.info().command().orElse("").contains("java"))).isEmpty();
    }

    @Test
    void personalErrorFromTheServerIsCountedByTheConsistencyRun() throws Exception {
        ConsistencyRun run = new ConsistencyRun(0);
        try (LoadSession session = new LoadSession(environment, 0, 1, LOGS.resolve("personal-error.log"))) {
            session.open(1, run, connection -> connection.subscribe("e", "/user/queue/errors"));
            Thread.sleep(1_000);
            session.connections.get(0).chat(environment.liveBroadcast(session.owner),
                    "{\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"content\":\" \"}", nanos -> { });
            for (int i = 0; i < 50 && run.failures() == 0; i++) {
                Thread.sleep(100);
            }
            assertThat(run.failures()).isEqualTo(1);
        }
    }

    @Test
    void connectionsOfAFailedBatchAreClosed() throws Exception {
        Queue<StompConnection> opened = new ConcurrentLinkedQueue<>();
        StompConnection.Listener ignored = new StompConnection.Listener() {
            @Override
            public void message(StompConnection connection, CharSequence frame, long nanos) {
            }

            @Override
            public void failure(StompConnection connection, boolean disconnected, String detail) {
            }
        };
        try (LoadSession session = new LoadSession(environment, 0, 0, LOGS.resolve("batch.log"))) {
            assertThatThrownBy(() -> session.open(5, ignored, connection -> {
                opened.add(connection);
                if (connection.index == 2) {
                    throw new IllegalStateException("준비 실패");
                }
            })).isInstanceOf(IllegalStateException.class).hasMessageContaining("준비 실패");

            assertThat((Collection<StompConnection>) opened).isNotEmpty().noneMatch(StompConnection::isOpen);
            assertThat(session.connections).isEmpty();
        }
    }
}
