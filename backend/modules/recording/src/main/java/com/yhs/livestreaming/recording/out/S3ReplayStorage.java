package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.ListedObject;
import com.yhs.livestreaming.recording.app.ReplayStorage;
import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.StoredObject;
import com.yhs.livestreaming.recording.app.UploadException;
import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.domain.MultipartDigest;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListMultipartUploadsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.MultipartUpload;

/**
 * S3 호환 Storage(SeaweedFS·R2). SDK의 자동 재시도를 끄므로 메서드가 보내는 요청은 정해져 있고, 다시 시도하는 일은 {@code UploadService}만
 * 한다(RC-D053). 다만 응답 없이 연결이 끊기면 JDK가 본문이 없는 요청(확인·조회·삭제)을 한 번 더 보낸다. 모두 두 번 보내도 결과가 같고, 본문이
 * 있는 요청(시작·조각·완성)은 되풀이하지 않는다. 조각 내용은 {@code Content-MD5}로 Storage가 검증한다. SDK 2.30부터 기본인 CRC32는 쓰지 않는다.
 */
@Component
@EnableConfigurationProperties(StorageProperties.class)
public class S3ReplayStorage implements ReplayStorage {

    private static final Logger log = LoggerFactory.getLogger(S3ReplayStorage.class);

    /** 4xx지만 보내던 내용이나 순서가 어긋난 것이라 처음부터 다시 하면 되는 오류. */
    private static final Set<String> RETRYABLE = Set.of("BadDigest", "ConditionalRequestConflict", "IncompleteBody",
            "InvalidPart", "NoSuchUpload", "RequestTimeout", "XAmzContentSHA256Mismatch");

    /**
     * @param connect  연결
     * @param response 요청을 다 보낸 뒤 응답을 기다리는 시간
     * @param call     요청 하나의 전체. 16MiB 조각이 초당 약 56KB보다 느리면 넘는다
     */
    record Timeouts(Duration connect, Duration response, Duration call) {
    }

    private final String bucket;
    /** 설정이 없거나 잘못됐으면 null. */
    private final S3Client s3;

    @Autowired
    public S3ReplayStorage(StorageProperties properties) {
        this(properties, new Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(60), Duration.ofMinutes(5)),
                HttpsURLConnection.getDefaultSSLSocketFactory());
    }

    S3ReplayStorage(StorageProperties properties, Timeouts timeouts, SSLSocketFactory tls) {
        List<String> problems = properties.problems();
        this.bucket = properties.bucket();
        this.s3 = problems.isEmpty() ? client(properties, timeouts, new LingeringSslSocketFactory(tls)) : null;
        if (properties.isEmpty()) {
            log.info("다시보기 Storage 설정이 없어 업로드하지 않는다. 녹화와 후처리는 계속한다");
        } else if (!problems.isEmpty()) {
            log.error("다시보기 Storage 설정이 없거나 잘못돼 업로드하지 않는다: recording.storage.{}", problems);
        }
    }

    private static S3Client client(StorageProperties properties, Timeouts timeouts, SSLSocketFactory tls) {
        return S3Client.builder().endpointOverride(URI.create(properties.endpoint()))
                .region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                .httpClient(UrlConnectionHttpClient.create(uri -> open(uri, timeouts, tls)))
                .overrideConfiguration(o -> o.retryStrategy(retry -> retry.maxAttempts(1))
                        .apiCallTimeout(timeouts.call()))
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .serviceConfiguration(o -> o.pathStyleAccessEnabled(true).chunkedEncodingEnabled(false))
                .build();
    }

    private static HttpURLConnection open(URI uri, Timeouts timeouts, SSLSocketFactory tls) {
        try {
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setConnectTimeout(Math.toIntExact(timeouts.connect().toMillis()));
            connection.setReadTimeout(Math.toIntExact(timeouts.response().toMillis()));
            if (connection instanceof HttpsURLConnection https) {
                https.setSSLSocketFactory(tls);
            }
            return connection;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @PreDestroy
    void close() {
        if (s3 != null) {
            s3.close();
        }
    }

    @Override
    public boolean isConfigured() {
        return s3 != null;
    }

    @Override
    public void checkAccess() throws UploadException {
        call("버킷 확인", () -> s3.headBucket(b -> b.bucket(bucket)));
    }

    @Override
    public Optional<StoredObject> find(String key) throws UploadException {
        return call("객체 확인", () -> {
            try {
                HeadObjectResponse found = s3.headObject(b -> b.bucket(bucket).key(key));
                return Optional.of(new StoredObject(found.contentLength(), unquoted(found.eTag())));
            } catch (AwsServiceException ex) {
                if (ex.statusCode() == 404) {
                    return Optional.empty();
                }
                throw ex;
            }
        });
    }

    @Override
    public StoredObject upload(String key, InputStream content, long sizeBytes, String sha256,
                               BooleanSupplier cancelled) throws UploadException {
        requireRunning(cancelled);
        String uploadId = call("업로드 시작", () -> s3.createMultipartUpload(b -> b.bucket(bucket).key(key)
                .contentType("video/mp4"))).uploadId();
        try {
            MultipartDigest digest = new MultipartDigest();
            List<CompletedPart> parts = new ArrayList<>();
            byte[] buffer = new byte[MultipartDigest.PART_SIZE];
            for (int read = read(content, buffer); read > 0; read = read(content, buffer)) {
                if (digest.size() + read > sizeBytes) {
                    throw changed();
                }
                parts.add(uploadPart(key, uploadId, parts.size() + 1, buffer, read, digest.add(buffer, read),
                        cancelled));
            }
            if (digest.size() != sizeBytes || !digest.sha256().equals(sha256)) {
                throw changed();
            }
            requireRunning(cancelled);
            call("업로드 완성", () -> s3.completeMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId)
                    .ifNoneMatch("*").multipartUpload(m -> m.parts(parts))));
            return new StoredObject(sizeBytes, digest.etag());
        } catch (UploadException | RuntimeException ex) {
            abortQuietly(key, uploadId);
            throw ex;
        }
    }

    private CompletedPart uploadPart(String key, String uploadId, int number, byte[] buffer, int length, byte[] md5,
                                     BooleanSupplier cancelled) throws UploadException {
        requireRunning(cancelled);
        try {
            String etag = call("조각 전송", () -> s3.uploadPart(b -> b.bucket(bucket).key(key).uploadId(uploadId)
                    .partNumber(number).contentMD5(Base64.getEncoder().encodeToString(md5)),
                    RequestBody.fromContentProvider(() -> new CancellableContent(buffer, length, cancelled), length,
                            "application/octet-stream"))).eTag();
            return CompletedPart.builder().partNumber(number).eTag(etag).build();
        } catch (UploadException ex) {
            requireRunning(cancelled); // 종료 때문에 끊은 것을 Storage 장애로 보지 않는다
            throw ex;
        }
    }

    private static int read(InputStream content, byte[] buffer) throws UploadException {
        try {
            return content.readNBytes(buffer, 0, buffer.length);
        } catch (IOException ex) {
            throw new UploadException(Reason.UNREADABLE, "로컬 결과를 읽지 못했다", ex);
        }
    }

    private static UploadException changed() {
        return new UploadException(Reason.CHANGED, "로컬 결과가 후처리 검증 때와 다르다");
    }

    private static void requireRunning(BooleanSupplier cancelled) throws UploadException {
        if (cancelled.getAsBoolean()) {
            throw new UploadException(Reason.CANCELLED, "취소됐다");
        }
    }

    /** 완성 응답을 잃은 경우에도 부른다. 이미 완성됐으면 취소할 업로드가 없다는 답만 오고 객체는 그대로다. */
    private void abortQuietly(String key, String uploadId) {
        try {
            abort(key, uploadId);
        } catch (UploadException ex) {
            log.warn("올리던 조각을 취소하지 못했다(기동 때와 하루 한 번 다시 찾는다): {}", ex.getMessage());
        }
    }

    private void abort(String key, String uploadId) throws UploadException {
        call("업로드 취소", () -> {
            try {
                return s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(uploadId));
            } catch (AwsServiceException ex) {
                if (ex.statusCode() == 404) {
                    return null;
                }
                throw ex;
            }
        });
    }

    @Override
    public void delete(String key) throws UploadException {
        call("객체 삭제", () -> s3.deleteObject(b -> b.bucket(bucket).key(key)));
    }

    @Override
    public List<ListedObject> list() throws UploadException {
        List<ListedObject> found = new ArrayList<>();
        String token = null;
        do {
            String after = token;
            ListObjectsV2Response page = call("객체 목록 조회", () -> s3.listObjectsV2(b -> b.bucket(bucket)
                    .prefix(UploadJob.KEY_PREFIX).continuationToken(after)));
            page.contents().forEach(object -> found.add(new ListedObject(object.key(),
                    new StoredObject(object.size(), unquoted(object.eTag())), object.lastModified())));
            token = Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
            if (Boolean.TRUE.equals(page.isTruncated()) && token == null) {
                throw new UploadException(Reason.TEMPORARY, "객체 목록이 끝나지 않았는데 다음 위치가 없다");
            }
        } while (token != null);
        return found;
    }

    @Override
    public int abortUnfinished() throws UploadException {
        List<MultipartUpload> found = new ArrayList<>();
        ListMultipartUploadsResponse page = null;
        do {
            ListMultipartUploadsResponse before = page;
            page = call("미완료 업로드 조회", () -> s3.listMultipartUploads(b -> b.bucket(bucket)
                    .prefix(UploadJob.KEY_PREFIX)
                    .keyMarker(before == null ? null : before.nextKeyMarker())
                    .uploadIdMarker(before == null ? null : before.nextUploadIdMarker())));
            found.addAll(page.uploads());
        } while (Boolean.TRUE.equals(page.isTruncated()));
        for (MultipartUpload upload : found) {
            abort(upload.key(), upload.uploadId());
        }
        return found.size();
    }

    private static String unquoted(String etag) {
        return etag == null ? "" : etag.replace("\"", "");
    }

    /** 예외의 원문에는 주소가 들어 있을 수 있어 메시지에 옮기지 않는다. */
    private static <T> T call(String action, Supplier<T> request) throws UploadException {
        try {
            return request.get();
        } catch (AwsServiceException ex) {
            String code = ex.awsErrorDetails() == null ? null : ex.awsErrorDetails().errorCode();
            throw new UploadException(reasonOf(ex.statusCode(), code),
                    action + " 거절: status=" + ex.statusCode() + ", code=" + code, ex);
        } catch (SdkException ex) {
            throw new UploadException(isAddressProblem(ex) ? Reason.MISCONFIGURED : Reason.TEMPORARY,
                    action + " 실패: " + rootOf(ex).getClass().getSimpleName(), ex);
        }
    }

    private static Reason reasonOf(int status, String code) {
        if (status == 412) {
            return Reason.EXISTS;
        }
        boolean refused = status >= 300 && status < 500 && status != 408 && status != 429;
        return refused && (code == null || !RETRYABLE.contains(code)) ? Reason.MISCONFIGURED : Reason.TEMPORARY;
    }

    /**
     * 주소나 인증서가 틀렸는지. 인증서 예외는 안쪽에 다른 원인이 더 있을 수 있어 전체를 본다. SSLHandshakeException은 협상 중에 연결이 끊겨도
     * 나오므로(원인 EOFException) 더 안쪽 원인이 없을 때만 설정 오류로 본다.
     */
    private static boolean isAddressProblem(Throwable failure) {
        for (Throwable cause = failure; cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof CertificateException) {
                return true;
            }
        }
        Throwable root = rootOf(failure);
        return root instanceof UnknownHostException || root instanceof SSLHandshakeException
                || root instanceof SSLPeerUnverifiedException;
    }

    private static Throwable rootOf(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    /** 취소하면 다음 읽기에서 실패해 보내던 요청을 끊는다. */
    private static final class CancellableContent extends InputStream {

        private static final int CHUNK = 64 * 1024;
        private final ByteArrayInputStream content;
        private final BooleanSupplier cancelled;

        private CancellableContent(byte[] buffer, int length, BooleanSupplier cancelled) {
            this.content = new ByteArrayInputStream(buffer, 0, length);
            this.cancelled = cancelled;
        }

        @Override
        public int read() throws IOException {
            requireSending();
            return content.read();
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            requireSending();
            return content.read(target, offset, Math.min(length, CHUNK));
        }

        private void requireSending() throws IOException {
            if (cancelled.getAsBoolean()) {
                throw new IOException("cancelled");
            }
        }
    }
}
