package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PlaybackStorage;
import com.yhs.livestreaming.recording.app.PlaybackStorageException;
import com.yhs.livestreaming.recording.app.PlaybackUrl;
import com.yhs.livestreaming.recording.app.StorageProperties;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpClient.Version;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

/**
 * 재생용 S3 호환 Storage(RC-D082). 시청자가 쓸 것과 같은 방식으로 서명한 URL의 첫 1바이트를 요청해 객체를 확인한다. HEAD의 404에는 본문이
 * 없어 객체가 없는 것과 버킷이 없는 것을 구분할 수 없다.
 *
 * <p>업로드가 쓰는 {@code HttpURLConnection}은 쓰지 않는다. 그쪽은 본문을 닫아도 512KB까지는 뒤에서 마저 받고, 조금씩 오는 응답을 전체 제한
 * 시간으로 끊을 수 없다. {@link HttpClient}는 필요한 만큼만 받고 끊으며, 취소하면 안에서 다시 보내던 것까지 끝난다. 이름 조회(DNS)만은
 * 취소할 수 없어, 부른 스레드가 운영체제의 제한 시간까지 기다릴 수 있다.
 */
@Component
@EnableConfigurationProperties(StorageProperties.class)
public class S3PlaybackStorage implements PlaybackStorage {

    /** 확인에만 쓰는 서명의 유효 시간. Backend 밖으로 나가지 않는다. */
    private static final Duration CHECK_VALIDITY = Duration.ofMinutes(1);
    /** 오류 코드를 읽는 데 충분하다. 이보다 긴 오류 본문은 더 받지 않는다. */
    private static final int ERROR_LIMIT = 8 * 1024;

    /**
     * @param connect 연결
     * @param total   이름 조회 뒤의 전체. 연결과 오류 본문을 받는 시간까지 들어간다
     */
    record Timeouts(Duration connect, Duration total) {
    }

    /** 이름 조회. 취소할 수 없어 부른 스레드를 붙잡는다. */
    interface HostLookup {
        void resolve(String host) throws UnknownHostException;
    }

    private final String bucket;
    private final String host;
    private final HostLookup lookup;
    private final Duration total;
    /** 설정이 없거나 잘못됐으면 아래 둘은 null이다. 알리는 일은 {@link S3ReplayStorage}가 한다. */
    private final S3Presigner presigner;
    private final HttpClient http;

    @Autowired
    public S3PlaybackStorage(StorageProperties properties) {
        this(properties, new Timeouts(Duration.ofSeconds(1), Duration.ofMillis(2500)), InetAddress::getByName);
    }

    S3PlaybackStorage(StorageProperties properties, Timeouts timeouts, HostLookup lookup) {
        this.lookup = lookup;
        this.bucket = properties.bucket();
        this.total = timeouts.total();
        if (!properties.problems().isEmpty()) {
            this.host = null;
            this.presigner = null;
            this.http = null;
            return;
        }
        this.host = URI.create(properties.endpoint()).getHost();
        this.presigner = S3Presigner.builder().endpointOverride(URI.create(properties.endpoint()))
                .region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
        this.http = HttpClient.newBuilder().version(Version.HTTP_1_1).followRedirects(Redirect.NEVER)
                .connectTimeout(timeouts.connect()).build();
    }

    @PreDestroy
    void close() {
        if (isConfigured()) {
            presigner.close();
        }
    }

    @Override
    public boolean isConfigured() {
        return http != null;
    }

    @Override
    public boolean exists(String objectKey) {
        try {
            // HttpClient에 맡기면 멈춘 조회가 제한 시간 뒤에도 그쪽 스레드에 남는다. 여기서 끝까지 기다리면 이어지는 요청은 JVM이 기억한 주소를 쓴다
            lookup.resolve(host);
        } catch (UnknownHostException ex) {
            throw new PlaybackStorageException("type=UnknownHostException");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(sign(objectKey, CHECK_VALIDITY).url()))
                .header("Range", "bytes=0-0").build();
        CompletableFuture<HttpResponse<String>> answer = http.sendAsync(request, info ->
                info.statusCode() == 404 ? new FirstBytes(ERROR_LIMIT) : new FirstBytes(0));
        HttpResponse<String> response;
        try {
            response = answer.get(total.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            throw new PlaybackStorageException("timeout");
        } catch (ExecutionException ex) { // 메시지에 주소가 들어 있을 수 있어 종류만 남긴다
            throw new PlaybackStorageException("type=" + ex.getCause().getClass().getSimpleName());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new PlaybackStorageException("interrupted");
        } finally {
            answer.cancel(true); // 끝났으면 아무 일도 없고, 아니면 연결을 끊는다
        }
        int status = response.statusCode();
        if (status == 200 || status == 206) {
            return true;
        }
        if (status == 404 && response.body().contains("<Code>NoSuchKey</Code>")) {
            return false;
        }
        throw new PlaybackStorageException("status=" + status);
    }

    @Override
    public PlaybackUrl sign(String objectKey, Duration validFor) {
        PresignedGetObjectRequest signed = presigner.presignGetObject(b -> b.signatureDuration(validFor)
                .getObjectRequest(get -> get.bucket(bucket).key(objectKey)));
        // 서명에 들어가는 시각은 초 단위로 버린 값이다
        return new PlaybackUrl(signed.url().toString(), signed.expiration().truncatedTo(ChronoUnit.SECONDS));
    }

    /** 본문을 정한 만큼만 받고 끊는다. 남은 본문이 있으면 연결도 닫힌다. */
    private static final class FirstBytes implements BodySubscriber<String> {

        private final CompletableFuture<String> body = new CompletableFuture<>();
        private final StringBuilder received = new StringBuilder();
        private final int limit;
        private Flow.Subscription subscription;

        FirstBytes(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<String> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            if (limit == 0) {
                finish();
            } else {
                subscription.request(1);
            }
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            buffers.forEach(buffer -> received.append(StandardCharsets.ISO_8859_1.decode(buffer)));
            if (received.length() >= limit) {
                finish();
            } else {
                subscription.request(1);
            }
        }

        private void finish() {
            subscription.cancel();
            onComplete();
        }

        @Override
        public void onError(Throwable failure) {
            body.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            body.complete(received.toString());
        }
    }
}
