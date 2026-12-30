package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.ListedObject;
import com.yhs.livestreaming.recording.app.StoredObject;
import com.yhs.livestreaming.recording.app.UploadException;
import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.out.S3ReplayStorage.Timeouts;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 실패할 때 보내는 요청 수와 제한 시간, 오류 구분(RC-T063). 다시 시도하는 일은 앱만 하므로 SDK와 JDK가 몰래 되풀이하면 안 된다. */
class S3ReplayStorageRequestTest {

    private static final byte[] CONTENT = "content".getBytes(StandardCharsets.US_ASCII);
    private static final String KEY = "recordings/a.mp4";

    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private HttpServer server;
    private volatile Handler handler;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            requests.add(exchange.getRequestMethod() + (query == null ? "" : " " + query));
            handler.handle(exchange);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        threads.shutdownNow();
    }

    private S3ReplayStorage storage() {
        return storage("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static S3ReplayStorage storage(String endpoint) {
        return new S3ReplayStorage(new StorageProperties(endpoint, "bucket", "access", "secret", null),
                new Timeouts(Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(3)),
                HttpsURLConnection.getDefaultSSLSocketFactory());
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/xml");
        boolean head = exchange.getRequestMethod().equals("HEAD");
        exchange.sendResponseHeaders(status, head || bytes.length == 0 ? -1 : bytes.length);
        if (!head) {
            exchange.getResponseBody().write(bytes);
        }
    }

    private static String error(String code) {
        return "<Error><Code>" + code + "</Code><Message>m</Message></Error>";
    }

    private static UploadException upload(S3ReplayStorage storage) {
        return catchThrowableOfType(UploadException.class, () -> storage.upload(KEY, new ByteArrayInputStream(CONTENT),
                CONTENT.length, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(CONTENT)),
                () -> false));
    }

    /** 조각까지는 받고 완성 요청에만 주어진 답을 한다. */
    private void answerCompletion(int status, String body) {
        handler = exchange -> {
            String query = String.valueOf(exchange.getRequestURI().getQuery());
            if (exchange.getRequestMethod().equals("POST") && query.startsWith("uploads")) {
                respond(exchange, 200, "<InitiateMultipartUploadResult><UploadId>u1</UploadId>"
                        + "</InitiateMultipartUploadResult>");
            } else if (exchange.getRequestMethod().equals("PUT")) {
                exchange.getResponseHeaders().add("ETag", "\"part\"");
                respond(exchange, 200, "");
            } else if (exchange.getRequestMethod().equals("POST")) {
                respond(exchange, status, body);
            } else {
                respond(exchange, 204, "");
            }
        };
    }

    @ParameterizedTest
    @CsvSource({"503, SlowDown, TEMPORARY", "500, InternalError, TEMPORARY", "429, TooManyRequests, TEMPORARY",
            "400, RequestTimeout, TEMPORARY", "403, AccessDenied, MISCONFIGURED",
            "403, InvalidAccessKeyId, MISCONFIGURED", "401, Unauthorized, MISCONFIGURED",
            "404, NoSuchBucket, MISCONFIGURED", "301, PermanentRedirect, MISCONFIGURED"})
    void asksOnceAndClassifiesTheAnswer(int status, String code, Reason expected) {
        handler = exchange -> respond(exchange, status, error(code));

        assertThat(upload(storage()).getReason()).isEqualTo(expected);

        assertThat(requests).as("SDK가 되풀이하지 않는다").hasSize(1);
    }

    /** 확인 요청의 오류에는 본문이 없어 상태 코드만으로 가린다. */
    @ParameterizedTest
    @CsvSource({"503, TEMPORARY", "403, MISCONFIGURED"})
    void classifiesHeadFailuresWithoutABody(int status, Reason expected) {
        handler = exchange -> respond(exchange, status, "");
        assertThat(catchThrowableOfType(UploadException.class, () -> storage().find(KEY)).getReason())
                .isEqualTo(expected);
        assertThat(requests).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"503, SlowDown, TEMPORARY", "409, ConditionalRequestConflict, TEMPORARY",
            "404, NoSuchUpload, TEMPORARY", "400, InvalidPart, TEMPORARY", "412, PreconditionFailed, EXISTS",
            // 완성 요청은 200으로 답한 뒤에도 본문으로 실패를 알릴 수 있다
            "200, InternalError, TEMPORARY"})
    void aRefusedCompletionIsAskedOnceAndThePartsAreAborted(int status, String code, Reason expected) {
        answerCompletion(status, error(code));

        assertThat(upload(storage()).getReason()).isEqualTo(expected);

        assertThat(requests).hasSize(4);
        assertThat(requests.get(2)).startsWith("POST uploadId=u1");
        assertThat(requests.get(3)).startsWith("DELETE").contains("uploadId=u1");
    }

    /** 응답 없이 끊기면 JDK가 스스로 다시 보낼 수 있다. 업로드를 이루는 요청은 하나씩만 가야 한다. */
    @ParameterizedTest
    @CsvSource({"POST uploads, 1", "PUT, 2", "POST uploadId, 3"})
    void aDroppedUploadRequestIsNotRepeatedByTheHttpClient(String dropped, int expectedRequests) {
        answerCompletion(200, "");
        Handler normal = handler;
        handler = exchange -> {
            if (requests.get(requests.size() - 1).startsWith(dropped)) {
                exchange.getRequestBody().readAllBytes();
            } else {
                normal.handle(exchange);
            }
        };

        assertThat(upload(storage()).getReason()).isEqualTo(Reason.TEMPORARY);

        assertThat(requests.stream().filter(request -> !request.startsWith("DELETE"))).hasSize(expectedRequests);
    }

    /** 본문이 없는 요청은 JDK가 한 번 더 보내는 것이 상한이다. */
    @Test
    void aDroppedCheckIsSentAtMostTwice() {
        handler = exchange -> { };
        assertThat(catchThrowableOfType(UploadException.class, () -> storage().find(KEY)).getReason())
                .isEqualTo(Reason.TEMPORARY);
        assertThat(requests).hasSizeBetween(1, 2);
    }

    @Test
    void refusedConnectionsAreTemporaryAndAnUnknownHostIsMisconfigured() {
        server.stop(0);
        assertThat(upload(storage()).getReason()).isEqualTo(Reason.TEMPORARY);
        assertThat(upload(storage("http://no-such-host.invalid:1")).getReason()).isEqualTo(Reason.MISCONFIGURED);
    }

    @Test
    void doesNotWaitForeverForAnAnswer() {
        CountDownLatch never = new CountDownLatch(1);
        handler = exchange -> {
            try {
                never.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        };
        long started = System.nanoTime();

        assertThat(upload(storage()).getReason()).isEqualTo(Reason.TEMPORARY);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2500));
        assertThat(requests).hasSize(1);
    }

    /** 종료할 때 보내던 조각을 끝까지 보내지 않는다. */
    @Test
    void cancellingInterruptsAPartThatIsBeingSent() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        byte[] large = new byte[16 * 1024 * 1024];
        answerCompletion(200, "");
        Handler normal = handler;
        handler = exchange -> {
            if (exchange.getRequestMethod().equals("PUT")) {
                exchange.getRequestBody().readNBytes(1024);
                cancelled.set(true);
                try {
                    exchange.getRequestBody().readAllBytes();
                } catch (IOException ex) {
                    requests.add("cut");
                }
                return;
            }
            normal.handle(exchange);
        };

        UploadException failure = catchThrowableOfType(UploadException.class, () -> storage().upload(KEY,
                new ByteArrayInputStream(large), large.length, "0".repeat(64), cancelled::get));

        assertThat(failure.getReason()).isEqualTo(Reason.CANCELLED);
        assertThat(requests).anyMatch(request -> request.startsWith("DELETE"));
    }

    /** 한 번에 1,000개까지만 온다. 뒤쪽을 빠뜨리면 있는 객체를 없다고 본다. */
    @Test
    void readsEveryPageOfTheObjectList() throws Exception {
        String item = "<Contents><Key>recordings/%s</Key><LastModified>2026-12-01T00:00:00.000Z</LastModified>"
                + "<ETag>&quot;e-1&quot;</ETag><Size>7</Size></Contents>";
        handler = exchange -> respond(exchange, 200, "<ListBucketResult>"
                + (exchange.getRequestURI().getQuery().contains("continuation-token=next")
                        ? "<IsTruncated>false</IsTruncated>" + item.formatted("b")
                        : "<IsTruncated>true</IsTruncated><NextContinuationToken>next</NextContinuationToken>"
                                + item.formatted("a")) + "</ListBucketResult>");

        assertThat(storage().list()).extracting(ListedObject::key).containsExactly("recordings/a", "recordings/b");
        assertThat(storage().list().get(0).object()).isEqualTo(new StoredObject(7, "e-1"));
    }

    @Test
    void doesNotPutTheAddressOrKeysInTheMessage() {
        handler = exchange -> respond(exchange, 403, error("AccessDenied"));
        assertThat(upload(storage()).getMessage()).doesNotContain("127.0.0.1").doesNotContain("access")
                .doesNotContain("secret").contains("403").contains("AccessDenied");
    }
}
