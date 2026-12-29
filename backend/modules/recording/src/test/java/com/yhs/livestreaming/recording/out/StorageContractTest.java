package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 업로드 설계가 기대는 Storage의 동작(RC-T018). 공식 문서에 없어 실제 SeaweedFS로 확인한다. 이미지 버전을 올렸을 때 이 중 하나라도
 * 달라지면 무결성 확인이나 덮어쓰기 방지가 조용히 사라진다.
 */
@Testcontainers
class StorageContractTest {

    private static final int PART = 5 * 1024 * 1024;
    private static final String BUCKET = "contract";

    @Container
    static SeaweedFsContainer storage = new SeaweedFsContainer();

    private static S3Client s3;

    @BeforeAll
    static void createBucket() {
        s3 = storage.rawClient();
        s3.createBucket(b -> b.bucket(BUCKET));
    }

    @Test
    void rejectsAPartWhoseMd5DoesNotMatch() {
        String key = "wrong-md5";
        String upload = start(key);

        S3Exception rejected = catchThrowableOfType(S3Exception.class,
                () -> s3.uploadPart(b -> b.bucket(BUCKET).key(key).uploadId(upload).partNumber(1)
                        .contentMD5(base64(md5(bytes(PART, 1)))), RequestBody.fromBytes(bytes(PART, 2))));

        assertThat(rejected).isNotNull();
        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(s3.listParts(b -> b.bucket(BUCKET).key(key).uploadId(upload)).parts()).isEmpty();
    }

    @Test
    void etagIsTheMd5OfPartMd5sWithThePartCount() {
        String etag = put("etag", null, bytes(PART, 1), bytes(1000, 2));

        byte[] digests = Arrays.copyOf(md5(bytes(PART, 1)), 32);
        System.arraycopy(md5(bytes(1000, 2)), 0, digests, 16, 16);
        String expected = "\"" + HexFormat.of().formatHex(md5(digests)) + "-2\"";
        assertThat(etag).isEqualTo(expected);
        var head = s3.headObject(b -> b.bucket(BUCKET).key("etag"));
        assertThat(head.eTag()).isEqualTo(expected);
        assertThat(head.contentLength()).isEqualTo(PART + 1000L);
    }

    @Test
    void refusesToOverwriteAnExistingObject() {
        String first = put("once", "*", bytes(1000, 1));

        S3Exception refused = catchThrowableOfType(S3Exception.class, () -> put("once", "*", bytes(1000, 2)));

        assertThat(refused).isNotNull();
        assertThat(refused.statusCode()).isEqualTo(412);
        assertThat(s3.headObject(b -> b.bucket(BUCKET).key("once")).eTag()).isEqualTo(first);
    }

    @Test
    void listsAndAbortsUnfinishedUploads() {
        String upload = start("unfinished");
        s3.uploadPart(b -> b.bucket(BUCKET).key("unfinished").uploadId(upload).partNumber(1),
                RequestBody.fromBytes(bytes(1000, 1)));
        assertThat(unfinished("unfinished")).containsExactly(upload);

        s3.abortMultipartUpload(b -> b.bucket(BUCKET).key("unfinished").uploadId(upload));

        assertThat(unfinished("unfinished")).isEmpty();
    }

    private static List<String> unfinished(String key) {
        return s3.listMultipartUploads(b -> b.bucket(BUCKET).prefix(key)).uploads().stream()
                .map(upload -> upload.uploadId()).toList();
    }

    private static String start(String key) {
        return s3.createMultipartUpload(b -> b.bucket(BUCKET).key(key).contentType("video/mp4")).uploadId();
    }

    private static String put(String key, String ifNoneMatch, byte[]... parts) {
        String upload = start(key);
        List<CompletedPart> done = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            int number = i + 1;
            byte[] part = parts[i];
            String etag = s3.uploadPart(b -> b.bucket(BUCKET).key(key).uploadId(upload).partNumber(number)
                    .contentMD5(base64(md5(part))), RequestBody.fromBytes(part)).eTag();
            done.add(CompletedPart.builder().partNumber(number).eTag(etag).build());
        }
        return s3.completeMultipartUpload(b -> b.bucket(BUCKET).key(key).uploadId(upload).ifNoneMatch(ifNoneMatch)
                .multipartUpload(m -> m.parts(done))).eTag();
    }

    private static byte[] bytes(int length, int value) {
        byte[] bytes = new byte[length];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }

    private static byte[] md5(byte[] bytes) {
        try {
            return MessageDigest.getInstance("MD5").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
