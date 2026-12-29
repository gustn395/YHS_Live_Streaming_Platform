package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.UploadException;
import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.domain.MultipartDigest;
import com.yhs.livestreaming.recording.out.S3ReplayStorage.Timeouts;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** R2처럼 HTTPS로 올릴 때의 제한 시간. TLS 소켓은 닫을 때도 쓰기 잠금을 기다려 HTTP와 다르게 멈출 수 있다. */
class S3ReplayStorageTlsTest {

    private static final char[] PASSWORD = "test-only".toCharArray();

    @TempDir
    private Path folder;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private SSLContext tls;
    private ServerSocket server;

    /** 실행할 때마다 새 인증서를 만들어 개인 키를 저장소에 두지 않는다. */
    @BeforeEach
    void start() throws Exception {
        Path store = folder.resolve("test.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-dname", "CN=localhost", "-ext",
                "san=dns:localhost", "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass",
                new String(PASSWORD)).redirectErrorStream(true).redirectOutput(folder.resolve("log").toFile()).start();
        assertThat(keytool.waitFor()).isZero();
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream content = Files.newInputStream(store)) {
            keys.load(content, PASSWORD);
        }
        KeyManagerFactory own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        own.init(keys, PASSWORD);
        TrustManagerFactory trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trusted.init(keys);
        tls = SSLContext.getInstance("TLS");
        tls.init(own.getKeyManagers(), trusted.getTrustManagers(), null);
        server = tls.getServerSocketFactory().createServerSocket(0);
        threads.execute(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    threads.execute(() -> answer(socket));
                } catch (IOException ex) {
                    return;
                }
            }
        });
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
        threads.shutdownNow();
    }

    /** 업로드 시작과 취소에는 답하고, 조각은 헤더만 읽은 뒤 더 받지 않는다. */
    private static void answer(Socket socket) {
        try (socket) {
            StringBuilder head = new StringBuilder();
            while (head.indexOf("\r\n\r\n") < 0) {
                int read = socket.getInputStream().read();
                if (read < 0) {
                    return;
                }
                head.append((char) read);
            }
            if (head.indexOf("PUT") == 0) {
                Thread.sleep(Duration.ofMinutes(5).toMillis());
            }
            String body = "<InitiateMultipartUploadResult><UploadId>u</UploadId></InitiateMultipartUploadResult>";
            socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: "
                    + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
        } catch (IOException ex) {
            // 클라이언트가 끊었다
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static Reason accessFailure(String endpoint, SSLSocketFactory factory) {
        S3ReplayStorage storage = new S3ReplayStorage(new StorageProperties(endpoint, "bucket", "access", "secret", null),
                new Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(10)), factory);
        return catchThrowableOfType(UploadException.class, storage::checkAccess).getReason();
    }

    /** 인증서 예외는 SSLHandshakeException 안쪽에 있고, 그 안에 다른 원인이 더 있을 수 있다. */
    @Test
    void anUntrustedCertificateIsAMisconfiguration() {
        assertThat(accessFailure("https://localhost:" + server.getLocalPort(),
                HttpsURLConnection.getDefaultSSLSocketFactory())).isEqualTo(Reason.MISCONFIGURED);
    }

    @Test
    void aCertificateForAnotherHostIsAMisconfiguration() {
        assertThat(accessFailure("https://127.0.0.1:" + server.getLocalPort(), tls.getSocketFactory()))
                .isEqualTo(Reason.MISCONFIGURED);
    }

    /** 지금 JDK는 협상 중에 호스트를 확인해 위의 예외를 낸다. 협상 뒤에 확인하는 경로의 예외도 같게 본다. */
    @Test
    void anUnverifiedPeerIsAMisconfiguration() {
        SSLSocketFactory unverified = mock(SSLSocketFactory.class, call -> {
            if (call.getMethod().getReturnType() == Socket.class) {
                throw new SSLPeerUnverifiedException("test");
            }
            return RETURNS_DEFAULTS.answer(call);
        });
        assertThat(accessFailure("https://localhost:" + server.getLocalPort(), unverified))
                .isEqualTo(Reason.MISCONFIGURED);
    }

    /** 원인이 없는 SSLHandshakeException이다. */
    @Test
    void havingNoProtocolInCommonIsAMisconfiguration() throws Exception {
        ((SSLServerSocket) server).setEnabledProtocols(new String[] {"TLSv1.3"});
        SSLContext old = SSLContext.getInstance("TLSv1.2");
        old.init(null, null, null);
        assertThat(accessFailure("https://localhost:" + server.getLocalPort(), old.getSocketFactory()))
                .isEqualTo(Reason.MISCONFIGURED);
    }

    /** 이것도 SSLHandshakeException이지만 원인이 EOFException이다. 서버가 재시작하는 동안에도 생기므로 기다리면 풀린다. */
    @Test
    void aConnectionDroppedDuringTheHandshakeIsTemporary() throws Exception {
        try (ServerSocket dropping = new ServerSocket(0)) {
            threads.execute(() -> {
                while (!dropping.isClosed()) {
                    try (Socket socket = dropping.accept()) {
                        socket.getInputStream().read(new byte[4096]);
                    } catch (IOException ex) {
                        // 테스트가 닫았다
                    }
                }
            });
            assertThat(accessFailure("https://localhost:" + dropping.getLocalPort(), tls.getSocketFactory()))
                    .isEqualTo(Reason.TEMPORARY);
        }
    }

    @Test
    void theCallTimeoutAlsoCutsAWriteThatTheServerStoppedReading() {
        S3ReplayStorage storage = new S3ReplayStorage(new StorageProperties("https://localhost:" + server.getLocalPort(),
                "bucket", "access", "secret", null),
                new Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(4)),
                tls.getSocketFactory());
        byte[] content = new byte[MultipartDigest.PART_SIZE];

        UploadException failure = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> catchThrowableOfType(UploadException.class, () -> storage.upload("recordings/a.mp4",
                        new ByteArrayInputStream(content), content.length, "0".repeat(64), () -> false)));

        assertThat(failure.getReason()).isEqualTo(Reason.TEMPORARY);
        assertThat(failure.getMessage()).contains("조각 전송").contains("Timeout");
    }
}
