package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.ListedObject;
import com.yhs.livestreaming.recording.app.StoredObject;
import com.yhs.livestreaming.recording.app.UploadException;
import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.domain.MultipartDigest;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 실제 SeaweedFS에 올리고 확인하고 정리한다(RC-T018·RC-T020·RC-T062·RC-T066). */
@Testcontainers
class S3ReplayStorageTest {

    private static final String BUCKET = "replays";

    @Container
    static SeaweedFsContainer server = new SeaweedFsContainer();

    private static S3Client raw;
    /** 조각 둘(16MiB와 1,000바이트). */
    private static final byte[] CONTENT = new byte[MultipartDigest.PART_SIZE + 1000];

    private final S3ReplayStorage storage = storage(BUCKET, SeaweedFsContainer.ACCESS_KEY,
            SeaweedFsContainer.SECRET_KEY);
    private final String key = "recordings/0123456789abcdef0123456789abcdef/" + UUID.randomUUID() + ".mp4";

    @BeforeAll
    static void prepare() {
        raw = server.rawClient();
        raw.createBucket(b -> b.bucket(BUCKET));
        new Random(1).nextBytes(CONTENT);
    }

    private static S3ReplayStorage storage(String bucket, String accessKey, String secretKey) {
        return new S3ReplayStorage(new StorageProperties(server.endpoint().toString(), bucket, accessKey, secretKey,
                null));
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private StoredObject upload(InputStream content) throws Exception {
        return storage.upload(key, content, CONTENT.length, sha256(CONTENT), () -> false);
    }

    private Reason failureOf(InputStream content) {
        UploadException failure = catchThrowableOfType(UploadException.class, () -> upload(content));
        assertThat(failure).isNotNull();
        return failure.getReason();
    }

    private static boolean exists(String key) {
        return raw.listObjectsV2(b -> b.bucket(BUCKET).prefix(key)).keyCount() > 0;
    }

    private static int unfinished() {
        return raw.listMultipartUploads(b -> b.bucket(BUCKET)).uploads().size();
    }

    @Test
    void storesExactlyWhatWasReadAndReportsTheSameEtagAsTheStorage() throws Exception {
        assertThat(storage.find(key)).isEmpty();

        StoredObject uploaded = upload(new ByteArrayInputStream(CONTENT));

        assertThat(uploaded.sizeBytes()).isEqualTo(CONTENT.length);
        assertThat(uploaded.etag()).endsWith("-2");
        assertThat(storage.find(key)).contains(uploaded);
        assertThat(raw.getObjectAsBytes(b -> b.bucket(BUCKET).key(key)).asByteArray()).isEqualTo(CONTENT);
        assertThat(raw.headObject(b -> b.bucket(BUCKET).key(key)).contentType()).isEqualTo("video/mp4");
        assertThat(unfinished()).isZero();
    }

    /** 파일 끝까지 읽은 뒤에야 다른 것을 알 수 있다. 그때도 완성하지 않아야 한다. */
    @Test
    void doesNotCompleteAnObjectWhenTheLocalContentChanged() {
        byte[] changed = CONTENT.clone();
        changed[changed.length - 1] ^= 1;

        assertThat(failureOf(new ByteArrayInputStream(changed))).isEqualTo(Reason.CHANGED);
        assertThat(exists(key)).isFalse();
        assertThat(unfinished()).as("올리던 조각도 남지 않는다").isZero();
    }

    @Test
    void doesNotCompleteWhenTheFileGrewOrShrank() {
        assertThat(failureOf(new ByteArrayInputStream(new byte[CONTENT.length + 1]))).isEqualTo(Reason.CHANGED);
        assertThat(failureOf(new ByteArrayInputStream(CONTENT, 0, CONTENT.length - 1))).isEqualTo(Reason.CHANGED);
        assertThat(exists(key)).isFalse();
        assertThat(unfinished()).isZero();
    }

    @Test
    void neverOverwritesAnExistingObject() {
        raw.putObject(b -> b.bucket(BUCKET).key(key), RequestBody.fromString("other"));

        assertThat(failureOf(new ByteArrayInputStream(CONTENT))).isEqualTo(Reason.EXISTS);
        assertThat(raw.getObjectAsBytes(b -> b.bucket(BUCKET).key(key)).asUtf8String()).isEqualTo("other");
        assertThat(unfinished()).isZero();
    }

    @Test
    void stopsBetweenPartsWhenCancelled() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        InputStream content = new FilterInputStream(new ByteArrayInputStream(CONTENT)) {
            private long total;

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int read = super.read(buffer, offset, length);
                total += read;
                cancelled.set(total > MultipartDigest.PART_SIZE);
                return read;
            }
        };

        UploadException failure = catchThrowableOfType(UploadException.class,
                () -> storage.upload(key, content, CONTENT.length, sha256(CONTENT), cancelled::get));

        assertThat(failure.getReason()).isEqualTo(Reason.CANCELLED);
        assertThat(exists(key)).isFalse();
        assertThat(unfinished()).isZero();
    }

    @Test
    void aLocalReadErrorIsNotAStorageError() {
        assertThat(failureOf(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk");
            }
        })).isEqualTo(Reason.UNREADABLE);
        assertThat(unfinished()).isZero();
    }

    @Test
    void abortsUploadsLeftByAKilledProcessAndKeepsFinishedObjects() throws Exception {
        upload(new ByteArrayInputStream(CONTENT));
        for (int i = 0; i < 2; i++) {
            String left = key + i;
            String id = raw.createMultipartUpload(b -> b.bucket(BUCKET).key(left)).uploadId();
            raw.uploadPart(b -> b.bucket(BUCKET).key(left).uploadId(id).partNumber(1), RequestBody.fromString("x"));
        }

        assertThat(storage.abortUnfinished()).isEqualTo(2);
        assertThat(unfinished()).isZero();
        assertThat(exists(key)).isTrue();
        assertThat(storage.abortUnfinished()).isZero();
    }

    @Test
    void listsOnlyReplayObjects() throws Exception {
        StoredObject uploaded = upload(new ByteArrayInputStream(CONTENT));
        raw.putObject(b -> b.bucket(BUCKET).key("other/" + UUID.randomUUID()), RequestBody.fromString("x"));

        List<ListedObject> found = storage.list();

        assertThat(found).allMatch(object -> object.key().startsWith("recordings/"));
        assertThat(found).filteredOn(object -> object.key().equals(key)).singleElement().satisfies(object -> {
            assertThat(object.object()).isEqualTo(uploaded);
            assertThat(object.modifiedAt()).isBetween(Instant.now().minusSeconds(120), Instant.now().plusSeconds(120));
        });
    }

    /** 같은 버킷에 다시보기가 아닌 것을 올리는 중이면 건드리지 않는다. */
    @Test
    void leavesUploadsThatAreNotReplays() throws Exception {
        String other = "other/" + java.util.UUID.randomUUID();
        String id = raw.createMultipartUpload(b -> b.bucket(BUCKET).key(other)).uploadId();
        try {
            assertThat(storage.abortUnfinished()).isZero();
            assertThat(unfinished()).isEqualTo(1);
        } finally {
            raw.abortMultipartUpload(b -> b.bucket(BUCKET).key(other).uploadId(id));
        }
    }

    @Test
    void deletesAnObjectAndAcceptsAMissingOne() throws Exception {
        upload(new ByteArrayInputStream(CONTENT));
        storage.delete(key);
        assertThat(exists(key)).isFalse();
        storage.delete(key);
    }

    @Test
    void tellsMisconfigurationFromTemporaryFailure() throws Exception {
        storage.checkAccess();

        assertThat(accessFailure(storage(BUCKET, SeaweedFsContainer.ACCESS_KEY, "wrong"))).isEqualTo(Reason.MISCONFIGURED);
        assertThat(accessFailure(storage(BUCKET, "wrong", SeaweedFsContainer.SECRET_KEY)))
                .isEqualTo(Reason.MISCONFIGURED);
        assertThat(accessFailure(storage("no-such-bucket", SeaweedFsContainer.ACCESS_KEY,
                SeaweedFsContainer.SECRET_KEY))).isEqualTo(Reason.MISCONFIGURED);
    }

    private static Reason accessFailure(S3ReplayStorage storage) {
        return catchThrowableOfType(UploadException.class, storage::checkAccess).getReason();
    }
}
