package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 측정 도구의 HTTP 요청이 응답 본문까지 제한 시간 안에 끝나고, 넘으면 요청을 취소하는지(RF-D018 (1)). */
class PerfHttpTimeoutTest {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch connectionClosed = new CountDownLatch(1);
    private HttpServer server;

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    /** 헤더와 본문 일부를 보낸 뒤 본문을 끝내지 않는 서버. 클라이언트가 연결을 끊으면 이어 쓰기가 실패한다. */
    private URI stallingBody() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 1_000);
            OutputStream body = exchange.getResponseBody();
            body.write("{\"ID\":".getBytes(StandardCharsets.UTF_8));
            body.flush();
            try {
                for (int i = 0; i < 100 && !release.await(100, TimeUnit.MILLISECONDS); i++) {
                    body.write(' ');
                    body.flush();
                }
            } catch (IOException closed) {
                connectionClosed.countDown();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @Test
    void 헤더_뒤_본문이_멈추면_제한_시간에_끝나고_요청을_취소한다() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(stallingBody()).build();

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThatThrownBy(
                () -> PerfBaselineMain.sendWithin(http, request, Duration.ofMillis(500)))
                .isInstanceOf(HttpTimeoutException.class));
        assertThat(connectionClosed.await(5, TimeUnit.SECONDS)).as("요청 취소로 연결이 끊겨 서버의 이어 쓰기가 실패한다").isTrue();
    }

    @Test
    void 기다리는_중_인터럽트되면_요청을_취소하고_인터럽트를_알린다() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(stallingBody()).build();
        Thread caller = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                return;
            }
            caller.interrupt();
        });
        interrupter.start();

        try {
            assertThatThrownBy(() -> PerfBaselineMain.sendWithin(http, request, Duration.ofSeconds(30)))
                    .isInstanceOf(InterruptedException.class);
        } finally {
            interrupter.join();
            Thread.interrupted();
        }
        assertThat(connectionClosed.await(5, TimeUnit.SECONDS)).as("요청 취소로 연결이 끊긴다").isTrue();
    }

    @Test
    void OTP_대기_중_메일_서버가_멈추면_대기_마감으로_판정하고_요청을_취소한다() throws Exception {
        String mailpit = stallingBody().toString().replaceAll("/$", "");

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThatThrownBy(
                () -> PerfBaselineMain.waitForOtp(http, mailpit, "perf_login_01", List.of(), Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("OTP 메일이 오지 않았다"));
        assertThat(connectionClosed.await(5, TimeUnit.SECONDS)).as("멈춘 요청은 취소된다").isTrue();
    }

    @Test
    void 제한_시간_안에_끝난_응답은_본문까지_돌려준다() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"))
                .build();

        assertThat(PerfBaselineMain.sendWithin(http, request, Duration.ofSeconds(5)).body()).isEqualTo("ok");
    }
}
