package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.StoredObject;
import com.yhs.livestreaming.recording.app.UploadException;
import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.domain.MultipartDigest;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 실제 R2에서 업로드가 기대는 동작을 확인한다(RC-T018·RC-T020). 자동 테스트가 아니다. 사용자가 만든 <b>테스트 전용</b> 버킷과 그 버킷에
 * 한정한 객체 읽기·쓰기 키를 {@code R2_ENDPOINT}·{@code R2_BUCKET}·{@code R2_ACCESS_KEY}·{@code R2_SECRET_KEY}로 줄 때만 실행한다. 버킷의 미완료
 * 업로드를 모두 취소하므로 다른 용도의 버킷을 쓰지 않는다. 값은 출력하지 않는다.
 */
@EnabledIfEnvironmentVariable(named = "R2_ENDPOINT", matches = "https://.+")
class R2ReplayStorageManualTest {

    private static final String BUCKET = System.getenv("R2_BUCKET");
    private static final byte[] CONTENT = new byte[MultipartDigest.PART_SIZE + 1000];

    static {
        new Random(1).nextBytes(CONTENT);
    }

    private final S3ReplayStorage storage = storage(System.getenv("R2_SECRET_KEY"));
    private final S3Client raw = S3Client.builder().endpointOverride(URI.create(System.getenv("R2_ENDPOINT")))
            .region(Region.of("auto")).credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                    System.getenv("R2_ACCESS_KEY"), System.getenv("R2_SECRET_KEY"))))
            .httpClient(UrlConnectionHttpClient.create())
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .serviceConfiguration(s3 -> s3.pathStyleAccessEnabled(true).chunkedEncodingEnabled(false)).build();
    private final String key = "recordings/r2-manual-test/" + UUID.randomUUID() + ".mp4";

    private static S3ReplayStorage storage(String secretKey) {
        return new S3ReplayStorage(new StorageProperties(System.getenv("R2_ENDPOINT"), BUCKET,
                System.getenv("R2_ACCESS_KEY"), secretKey, null));
    }

    private StoredObject upload(byte[] content) throws Exception {
        return storage.upload(key, new ByteArrayInputStream(content), CONTENT.length,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(CONTENT)), () -> false);
    }

    private int unfinished() {
        return raw.listMultipartUploads(b -> b.bucket(BUCKET)).uploads().size();
    }

    @AfterEach
    void leaveNothing() throws Exception {
        storage.delete(key);
        storage.abortUnfinished();
        assertThat(storage.find(key)).isEmpty();
        assertThat(unfinished()).isZero();
    }

    @Test
    void uploadsVerifiesAndNeverOverwrites() throws Exception {
        storage.checkAccess();
        StoredObject uploaded = upload(CONTENT);
        assertThat(storage.find(key)).as("R2의 크기와 ETag가 로컬 계산값과 같다").contains(uploaded);
        assertThat(raw.getObjectAsBytes(b -> b.bucket(BUCKET).key(key)).asByteArray()).isEqualTo(CONTENT);

        assertThat(catchThrowableOfType(UploadException.class, () -> upload(CONTENT)).getReason())
                .isEqualTo(Reason.EXISTS);
        assertThat(storage.find(key)).contains(uploaded);
        assertThat(unfinished()).isZero();
    }

    @Test
    void refusesAPartWithAWrongMd5AndAChangedFile() throws Exception {
        String id = raw.createMultipartUpload(b -> b.bucket(BUCKET).key(key)).uploadId();
        String wrong = Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(new byte[] {1}));
        S3Exception refused = catchThrowableOfType(S3Exception.class, () -> raw.uploadPart(b -> b.bucket(BUCKET).key(key)
                .uploadId(id).partNumber(1).contentMD5(wrong), RequestBody.fromString("content")));
        assertThat(refused).isNotNull();
        assertThat(refused.statusCode()).isEqualTo(400);

        byte[] changed = CONTENT.clone();
        changed[changed.length - 1] ^= 1;
        assertThat(catchThrowableOfType(UploadException.class, () -> upload(changed)).getReason())
                .isEqualTo(Reason.CHANGED);
        assertThat(storage.find(key)).isEmpty();
    }

    @Test
    void abortsWhatAKilledProcessLeft() throws Exception {
        String id = raw.createMultipartUpload(b -> b.bucket(BUCKET).key(key)).uploadId();
        raw.uploadPart(b -> b.bucket(BUCKET).key(key).uploadId(id).partNumber(1), RequestBody.fromString("x"));
        assertThat(unfinished()).isPositive();
        assertThat(storage.abortUnfinished()).isPositive();
        assertThat(unfinished()).isZero();
    }

    @Test
    void aWrongKeyIsAMisconfiguration() {
        assertThat(catchThrowableOfType(UploadException.class, () -> storage("0".repeat(64)).checkAccess()).getReason())
                .isEqualTo(Reason.MISCONFIGURED);
    }
}
