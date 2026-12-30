package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yhs.livestreaming.recording.app.PlaybackStorageException;
import com.yhs.livestreaming.recording.app.PlaybackUrl;
import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.out.S3PlaybackStorage.Timeouts;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 객체 확인이 보내는 요청, 받는 양, 걸리는 시간, 연결 정리(RC-T032·RC-T033·RC-T082). 소켓을 직접 다루는 서버라 클라이언트가 연결을 언제
 * 끊었는지 본다.
 */
@Timeout(60)
class S3PlaybackStorageRequestTest {

    private static final String KEY = "recordings/a.mp4";
    private static final Timeouts TIMEOUTS =
            new Timeouts(Duration.ofMillis(500), Duration.ofMillis(1500));

    private interface Answer {
        void write(OutputStream out) throws Exception;
    }

    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final List<List<String>> requests = new CopyOnWriteArrayList<>();
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger accepted = new AtomicInteger();
    private ServerSocket server;
    private S3PlaybackStorage storage;
    private volatile Answer answer;

    @BeforeEach
    void start() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        threads.submit(() -> {
            while (true) {
                Socket socket = server.accept();
                open.incrementAndGet();
                accepted.incrementAndGet();
                threads.submit(() -> serve(socket));
            }
        });
        storage = storage("http://127.0.0.1:" + server.getLocalPort());
    }

    private static S3PlaybackStorage storage(String endpoint) {
        return new S3PlaybackStorage(new StorageProperties(endpoint, "bucket", "access-value", "secret-value", null),
                TIMEOUTS, InetAddress::getByName);
    }

    /** 답한 뒤에는 클라이언트가 끊을 때까지 기다린다. 끊지 않으면 {@code open}이 줄지 않는다. */
    private void serve(Socket socket) {
        try (socket) {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.US_ASCII));
            while (true) {
                List<String> lines = new CopyOnWriteArrayList<>();
                for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                    lines.add(line);
                }
                if (lines.isEmpty()) {
                    return;
                }
                requests.add(lines);
                answer.write(socket.getOutputStream());
                socket.getOutputStream().flush();
            }
        } catch (Exception ex) {
            // 클라이언트가 끊었다
        } finally {
            open.decrementAndGet();
        }
    }

    @AfterEach
    void stop() throws IOException {
        storage.close();
        server.close();
        threads.shutdownNow();
    }

    private void respond(String status, String body) {
        answer = out -> out.write(("HTTP/1.1 " + status + "\r\nContent-Type: application/xml\r\nContent-Length: "
                + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
    }

    private static String error(String code) {
        return "<Error><Code>" + code + "</Code><Message>m</Message></Error>";
    }

    private void assertEveryConnectionIsClosed() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (open.get() > 0 && System.nanoTime() - deadline < 0) {
            Thread.sleep(5);
        }
        assertThat(open).as("연결을 모두 끊었다").hasValue(0);
    }

    /** 끝까지 받은 짧은 응답의 연결은 끊지 않고 다시 쓴다. 덜 받았다면 다시 쓸 수 없어 새로 연결한다. */
    private void assertTheConnectionIsReused() {
        int before = requests.size();
        try {
            storage.exists(KEY);
        } catch (PlaybackStorageException ex) {
            // 답은 앞과 같다
        }
        assertThat(requests).hasSize(before + 1);
        assertThat(accepted).as("새 연결을 만들지 않았다").hasValue(1);
    }

    private PlaybackStorageException failure() {
        PlaybackStorageException ex = catchThrowableOfType(PlaybackStorageException.class, () -> storage.exists(KEY));
        assertThat(ex).as("확인하지 못한 것으로 끝났다").isNotNull();
        return ex;
    }

    @Test
    void asksForOneByteOnceAndClosesTheConnection() throws Exception {
        answer = out -> out.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/9\r\nContent-Length: 1"
                + "\r\n\r\nx").getBytes(StandardCharsets.US_ASCII));

        assertThat(storage.exists(KEY)).isTrue();

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).get(0)).startsWith("GET /bucket/recordings/a.mp4");
        assertThat(requests.get(0)).anyMatch(line -> line.equalsIgnoreCase("Range: bytes=0-0"));
        assertEveryConnectionIsClosed();
    }

    /** Range를 무시하고 1GB를 보내도 소켓 버퍼에 들어온 만큼만 받고 끊는다. {@code HttpURLConnection}이라면 400KB는 뒤에서 마저 받는다. */
    @ParameterizedTest
    @ValueSource(longs = {1_000_000_000L, 400_000L})
    void doesNotDownloadTheVideoWhenTheRangeIsIgnored(long size) throws Exception {
        AtomicLong written = new AtomicLong();
        answer = out -> {
            out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + size + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = new byte[1000];
            while (written.get() < size) {
                out.write(chunk);
                written.addAndGet(chunk.length);
                if (written.get() % 20_000 == 0) {
                    Thread.sleep(1);
                }
            }
        };

        long started = System.nanoTime();
        assertThat(storage.exists(KEY)).isTrue();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
        assertEveryConnectionIsClosed();
        assertThat(written.get()).as("보내는 쪽이 끊긴 것을 알 때까지 보낸 양").isLessThan(Math.min(size, 8_000_000L));
        assertThat(requests).hasSize(1);
    }

    @Test
    void doesNotDownloadAChunkedVideo() throws Exception {
        AtomicLong written = new AtomicLong();
        answer = out -> {
            out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = ("1000\r\n" + "x".repeat(4096) + "\r\n").getBytes(StandardCharsets.US_ASCII);
            while (written.get() < 1_000_000_000L) {
                out.write(chunk);
                written.addAndGet(4096);
            }
        };

        assertThat(storage.exists(KEY)).isTrue();

        assertEveryConnectionIsClosed();
        assertThat(written.get()).isLessThan(16_000_000L);
    }

    @Test
    void onlyAClearAnswerMeansAbsent() throws Exception {
        respond("404 Not Found", error("NoSuchKey"));
        assertThat(storage.exists(KEY)).isFalse();
        assertThat(requests).hasSize(1);
        assertTheConnectionIsReused();
    }

    /** 오류 본문도 필요한 만큼만 받는다. */
    @Test
    void doesNotDownloadAnEndlessErrorBody() throws Exception {
        AtomicLong written = new AtomicLong();
        answer = out -> {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 1000000000\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            while (written.get() < 1_000_000_000L) {
                out.write(new byte[1000]);
                written.addAndGet(1000);
            }
        };
        failure();
        assertEveryConnectionIsClosed();
        assertThat(written.get()).isLessThan(16_000_000L);
    }

    /** 404라도 버킷이 없거나 중간 서버가 답한 것이면 객체가 없는지 모른다. */
    @ParameterizedTest
    @CsvSource({"404 Not Found, NoSuchBucket", "404 Not Found, ''", "404 Not Found, <html>nginx</html>",
            "403 Forbidden, AccessDenied", "403 Forbidden, SignatureDoesNotMatch", "401 Unauthorized, Unauthorized",
            "416 Range Not Satisfiable, InvalidRange", "429 Too Many Requests, TooManyRequests",
            "500 Internal Server Error, InternalError", "503 Service Unavailable, SlowDown",
            "500 Internal Server Error, NoSuchKey", "204 No Content, ''"})
    void everythingElseIsUnknownAndAskedOnce(String status, String code) throws Exception {
        respond(status, code == null || code.isEmpty() || code.startsWith("<") ? String.valueOf(code) : error(code));

        assertThat(failure()).hasNoCause();

        assertThat(requests).as("되풀이하지 않는다").hasSize(1);
        if (status.startsWith("404") || status.startsWith("204")) {
            assertTheConnectionIsReused();
        } else {
            assertEveryConnectionIsClosed();
        }
    }

    @Test
    void doesNotFollowARedirect() throws Exception {
        answer = out -> out.write(("HTTP/1.1 301 Moved\r\nLocation: http://127.0.0.1:" + server.getLocalPort()
                + "/other\r\nContent-Length: 0\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        failure();
        assertThat(requests).hasSize(1);
    }

    /** 답이 없거나, 헤더나 오류 본문을 조금씩 끝없이 보내도 정한 시간에 끝나고 연결이 남지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"SILENT", "HEADERS", "ERROR_BODY"})
    void endsInTimeHoweverTheServerStalls(String kind) throws Exception {
        answer = out -> {
            if (kind.equals("SILENT")) {
                Thread.sleep(3_000);
            }
            out.write((kind.equals("HEADERS") ? "HTTP/1.1 200 OK\r\nX-Slow: "
                    : "HTTP/1.1 404 Not Found\r\nContent-Length: 1000000\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            while (true) { // 계속 오고 있으므로 읽기 제한 시간으로는 끝나지 않는다
                out.write('x');
                out.flush();
                Thread.sleep(100);
            }
        };

        long started = System.nanoTime();
        failure();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2500));
        assertThat(requests.size()).as("JDK가 다시 보내도 한 번뿐이다").isLessThanOrEqualTo(2);
        assertEveryConnectionIsClosed();
    }

    @Test
    void aDroppedRequestIsSentAtMostTwice() {
        answer = out -> {
            throw new SocketException("drop");
        };
        failure();
        assertThat(requests.size()).isLessThanOrEqualTo(2);
    }

    @Test
    void aRefusedConnectionIsUnknown() throws Exception {
        server.close();
        failure();
    }

    /** 이름 조회는 취소할 수 없다. 끝나기 전에 돌아오면 남은 조회가 동시 실행 수에서 빠진다. */
    @Test
    void doesNotReturnOrConnectWhileTheNameIsStillBeingResolved() throws Exception {
        respond("206 Partial Content", "x");
        CountDownLatch resolved = new CountDownLatch(1);
        List<String> hosts = new CopyOnWriteArrayList<>();
        S3PlaybackStorage slow = new S3PlaybackStorage(new StorageProperties("http://127.0.0.1:" + server.getLocalPort(),
                "bucket", "access-value", "secret-value", null), TIMEOUTS, host -> {
            hosts.add(host);
            awaitUninterruptibly(resolved);
        });
        Future<Boolean> found = threads.submit(() -> slow.exists(KEY));

        assertThatThrownBy(() -> found.get(2, TimeUnit.SECONDS)).as("제한 시간 1.5초가 지나도").isInstanceOf(TimeoutException.class);
        assertThat(requests).isEmpty();
        resolved.countDown();

        assertThat(found.get(5, TimeUnit.SECONDS)).isTrue();
        assertThat(hosts).containsExactly("127.0.0.1");
        slow.close();
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        while (true) {
            try {
                latch.await();
                return;
            } catch (InterruptedException ex) {
                // 실제 이름 조회도 중단되지 않는다
            }
        }
    }

    @Test
    void anUnresolvedNameIsUnknown() {
        storage = new S3PlaybackStorage(new StorageProperties("http://127.0.0.1:" + server.getLocalPort(), "bucket",
                "access-value", "secret-value", null), TIMEOUTS, host -> {
            throw new UnknownHostException(host);
        });
        assertThat(failure()).hasMessage("type=UnknownHostException");
        assertThat(requests).isEmpty();
    }

    /** 앞 요청의 제한 시간이 뒤 요청의 연결을 끊지 않는다. */
    @Test
    void anEarlierDeadlineDoesNotAffectTheNextRequest() throws Exception {
        respond("404 Not Found", error("NoSuchKey"));
        for (int i = 0; i < 20; i++) {
            assertThat(storage.exists(KEY)).isFalse();
            Thread.sleep(100);
        }
        assertThat(requests).hasSize(20);
    }

    @Test
    void theFailureTellsNothingAboutTheRequest() {
        respond("403 Forbidden", error("AccessDenied"));
        assertThat(failure().toString()).doesNotContain("127.0.0.1", "bucket", KEY, "access-value", "Signature", "X-Amz");
    }

    // ---- 서명 ----

    @Test
    void signsWithoutAskingTheStorage() {
        Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        PlaybackUrl signed = storage.sign(KEY, Duration.ofSeconds(90));

        assertThat(requests).isEmpty();
        assertThat(signed.url()).startsWith("http://127.0.0.1:" + server.getLocalPort() + "/bucket/recordings/a.mp4?")
                .contains("X-Amz-Expires=90", "X-Amz-SignedHeaders=host").doesNotContain("secret-value");
        assertThat(signed.expiresAt()).as("서명 시각은 초 단위라 만료도 초 단위다")
                .isBetween(before.plusSeconds(90), Instant.now().plusSeconds(90))
                .isEqualTo(signed.expiresAt().truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void isNotConfiguredWithoutEverySetting() {
        assertThat(storage.isConfigured()).isTrue();
        for (S3PlaybackStorage missing : List.of(
                new S3PlaybackStorage(new StorageProperties("", "", "", "", null), TIMEOUTS, InetAddress::getByName),
                new S3PlaybackStorage(new StorageProperties("http://h", "bucket", "a", "", null), TIMEOUTS, InetAddress::getByName))) {
            assertThat(missing.isConfigured()).isFalse();
            missing.close();
        }
    }
}
