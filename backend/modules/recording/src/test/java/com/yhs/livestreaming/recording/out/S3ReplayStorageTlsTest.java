package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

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
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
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
