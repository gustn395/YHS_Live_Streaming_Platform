package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
    void logFileFailureIsReportedAsTheCause() throws Exception {
        Path directory = Files.createDirectories(LOGS.resolve("log-is-a-directory"));

        assertThatThrownBy(() -> ServerProcess.start(environment, 0, "512m", directory))
                .isInstanceOf(IllegalStateException.class).hasCauseInstanceOf(IOException.class);
    }

    @Test
    void environmentIsNotClearedWhileItsServerIsStillAlive() throws Exception {
        ServerProcess server = ServerProcess.start(environment, 0, "512m", LOGS.resolve("alive.log"));
        try {
            long kept = environment.member("kept");
            assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class).hasMessageContaining("서버");
            try (Connection db = environment.connect(); Statement sql = db.createStatement();
                    ResultSet row = sql.executeQuery("SELECT username FROM members WHERE id = " + kept)) {
                assertThat(row.next()).as("거부하면 저장한 회원이 그대로 있다").isTrue();
                assertThat(row.getString(1)).isEqualTo("kept");
            }
        } finally {
            server.kill();
        }
        environment.reset();
    }

    @Test
    void personalErrorFromTheServerIsCountedByTheConsistencyRun() throws Exception {
        ConsistencyRun run = new ConsistencyRun(0);
        try (LoadSession session = new LoadSession(environment, 0, 1, LOGS.resolve("personal-error.log"))) {
            session.open(1, run, connection -> connection.subscribe("e", "/user/queue/errors"));
            assertThat(Duration.between(Instant.now(), session.tokensExpireAt())) // 서버가 실제로 발급한 만료 시각
                    .isBetween(Duration.ofMinutes(13), Duration.ofMinutes(15));
            Thread.sleep(1_000);
            session.connections.get(0).chat(environment.liveBroadcast(session.owner),
                    "{\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"content\":\" \"}", nanos -> { });
            for (int i = 0; i < 50 && run.failures() == 0; i++) {
                Thread.sleep(100);
            }
            assertThat(run.failures()).isEqualTo(1);
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        while (true) {
            try {
                latch.await();
                return;
            } catch (InterruptedException ignored) {
                // 계속 기다린다
            }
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
            CountDownLatch openedLate = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            IllegalStateException expected = new IllegalStateException("2번 준비 실패");
            long start = System.nanoTime();
            try {
                assertThatThrownBy(() -> session.open(5, ignored, connection -> {
                    opened.add(connection);
                    if (connection.index == 2) {
                        if (!openedLate.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("4번 연결이 준비를 시작하지 않았다");
                        }
                        throw expected;
                    }
                    if (connection.index == 4) { // 인터럽트를 듣지 않고 실패가 정해진 뒤에 준비를 마친다
                        openedLate.countDown();
                        awaitUninterruptibly(release);
                    }
                })).isInstanceOf(IllegalStateException.class).hasMessageContaining("연결 준비 실패")
                        .cause().isSameAs(expected);
                assertThat(System.nanoTime() - start).isLessThan(20_000_000_000L);
                assertThat(opened).as("늦게 준비를 마치는 연결도 정리 대상이다")
                        .anyMatch(connection -> connection.index == 4);
            } finally {
                release.countDown();
            }

            for (int i = 0; i < 50 && opened.stream().anyMatch(StompConnection::isOpen); i++) {
                Thread.sleep(100);
            }
            assertThat((Collection<StompConnection>) opened).isNotEmpty().noneMatch(StompConnection::isOpen);
            assertThat(session.connections).isEmpty();
        }
    }
}
