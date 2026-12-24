package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentGateway;
import com.yhs.livestreaming.donation.out.TossPaymentsClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * DN-T020: JDK HttpClient의 진단 옵션을 켜도 시크릿 키와 {@code paymentKey}가 출력되지 않는다(DN-D019 (3), DN-D025). 옵션은 JVM이 시작할 때 읽히고 일부는
 * 로거를 거치지 않고 stderr에 바로 쓰므로, 별도 JVM을 띄워 실제 stdout·stderr를 확인한다. 로그 설정은 운영 {@code application.yml}을 쓴다.
 */
class TossHttpDebugOutputTest {

    /** 실제 키가 아닌 표식. */
    private static final String SECRET_MARK = "test_gsk_SECRETMARK0000";
    private static final String BASIC_MARK =
            Base64.getEncoder().encodeToString((SECRET_MARK + ":").getBytes(StandardCharsets.UTF_8));
    private static final String PAYMENT_MARK = "PAYMENTKEYMARK";
    private static final String FINISHED = "CHILD-FINISHED";
    private static final String INTERNAL_CLIENT_LOGGER = "jdk.internal.httpclient";

    @TempDir
    private Path temp;
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;

    private record Child(int exitCode, String output) {
    }

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    /** 대역 서버는 HTTP/1.1이라 {@code hpack} 옵션 두 개는 기동과 호출만 확인한다. HTTP/2에서의 출력은 여기서 보지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"-Djdk.httpclient.HttpClient.log=all", "-Djdk.internal.httpclient.hpack.debug=true",
            "-Djdk.internal.httpclient.websocket.debug=true", "-Djdk.internal.httpclient.debug=false",
            "-Djdk.internal.httpclient.hpack.log.level=NONE"})
    void theApplicationLogSettingsKeepTheKeysOut(String option) throws Exception {
        Child child = run(option);

        assertThat(child.output()).contains(FINISHED).doesNotContain(SECRET_MARK, BASIC_MARK, PAYMENT_MARK);
        assertThat(child.exitCode()).isZero();
        assertThat(requests).hasValue(2);
    }

    /** 두 옵션은 로거 설정과 관계없이 요청 URI나 HTTP/2 요청 헤더(시크릿 키 포함)를 바로 출력하므로 기동을 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"-Djdk.internal.httpclient.debug=true", "-Djdk.internal.httpclient.debug=TRUE",
            "-Djdk.internal.httpclient.debug=err", "-Djdk.internal.httpclient.hpack.log.level=NORMAL",
            "-Djdk.internal.httpclient.hpack.log.level=extra"})
    void directDebugOutputFailsStartup(String option) throws Exception {
        Child child = run(option);

        String name = option.substring("-D".length(), option.indexOf('='));
        assertThat(child.output()).contains(name + "를 켜면").doesNotContain(FINISHED)
                .doesNotContain(SECRET_MARK, BASIC_MARK, PAYMENT_MARK);
        assertThat(child.exitCode()).isNotZero();
        assertThat(requests).hasValue(0);
    }

    /** 대조군: 로거를 다시 켜면 표식이 출력된다. 위 테스트가 출력을 실제로 보고 있다는 근거다. */
    @Test
    void theMarksAreVisibleWhenTheLoggerIsTurnedOn() throws Exception {
        Child child = run("-Djdk.httpclient.HttpClient.log=all", "-Dlogging.level.jdk.httpclient.HttpClient=INFO");

        assertThat(child.output()).contains(FINISHED, BASIC_MARK, PAYMENT_MARK);
    }

    /**
     * 진단 옵션 없이 전체 로그 수준만 올려도 JDK 내부 디버그 로그({@code jdk.internal.httpclient})가 요청 URL의 {@code paymentKey}를 남길 수
     * 있다. 운영 {@code application.yml}이 이 로거를 끄므로 TRACE에서도 나오지 않는다. 기동 거부({@link #directDebugOutputFailsStartup})와는
     * 다른 경로다.
     */
    @Test
    void theApplicationLogSettingsKeepTheInternalClientLogOffAtTraceLevel() throws Exception {
        Child child = run("-Dlogging.level.root=TRACE");

        assertThat(child.output()).contains(FINISHED).contains(" TRACE ")
                .doesNotContain(INTERNAL_CLIENT_LOGGER, SECRET_MARK, BASIC_MARK, PAYMENT_MARK);
        assertThat(child.exitCode()).isZero();
        assertThat(requests).hasValue(2);
    }

    /** 대조군: 운영 설정이 끈 내부 로거만 다시 켜면 같은 조건에서 {@code paymentKey}가 출력된다. */
    @Test
    void thePaymentKeyIsVisibleWhenTheInternalClientLoggerIsTurnedOn() throws Exception {
        Child child = run("-Dlogging.level.root=TRACE", "-Dlogging.level." + INTERNAL_CLIENT_LOGGER + "=TRACE");

        assertThat(child.output()).contains(FINISHED, INTERNAL_CLIENT_LOGGER, PAYMENT_MARK);
        assertThat(child.exitCode()).isZero();
        assertThat(requests).hasValue(2);
    }

    private Child run(String... options) throws Exception {
        // 클래스패스가 Windows 명령줄 길이 제한을 넘을 수 있어 인자 파일로 준다
        Path arguments = Files.writeString(temp.resolve("child.args"),
                "-cp \"" + System.getProperty("java.class.path").replace("\\", "/") + "\"");
        Path output = temp.resolve("child.log");
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of(options));
        command.addAll(List.of("-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8", "@" + arguments,
                ChildMain.class.getName(), "--toss.payments.secret-key=" + SECRET_MARK,
                "--toss.payments.base-url=http://127.0.0.1:" + server.getAddress().getPort()));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        // 개발 PC·CI의 설정이 섞이지 않게 한다
        builder.environment().keySet().removeIf(key -> {
            String name = key.toUpperCase(Locale.ROOT);
            return name.startsWith("TOSS_") || name.startsWith("LOGGING_") || name.startsWith("SPRING_")
                    || name.endsWith("JAVA_OPTIONS") || name.equals("JAVA_TOOL_OPTIONS");
        });
        Process process = builder.start();
        try {
            boolean ended = process.waitFor(60, TimeUnit.SECONDS);
            assertThat(ended).as(() -> "자식 JVM이 60초 안에 끝나지 않음. 출력: " + read(output)).isTrue();
        } finally {
            process.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
        }
        return new Child(process.exitValue(), read(output));
    }

    private static String read(Path output) {
        try {
            return Files.readString(output);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 자식 JVM: 운영 로그 설정과 Toss 클라이언트만으로 기동해 승인·조회를 한 번씩 부른다. */
    static class ChildMain {

        public static void main(String[] args) {
            try (var context = new SpringApplicationBuilder(ChildConfig.class).web(WebApplicationType.NONE).run(args)) {
                PaymentGateway gateway = context.getBean(PaymentGateway.class);
                gateway.approve(new PaymentApprovalCommand(PAYMENT_MARK, "order", 1_000));
                gateway.findPayment(PAYMENT_MARK);
                System.out.println(FINISHED);
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(TossPaymentsClient.class)
    static class ChildConfig {
    }
}
