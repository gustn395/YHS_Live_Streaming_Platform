package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.recording.app.PlaybackStorageException;
import com.yhs.livestreaming.recording.app.PlaybackUrl;
import com.yhs.livestreaming.recording.app.StorageProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 실제 SeaweedFS에서 객체 확인과 서명 URL(RC-T032·RC-T033). */
@Testcontainers
class S3PlaybackStorageTest {

    private static final String BUCKET = "replays";
    private static final String KEY = "recordings/a.mp4";

    @Container
    static SeaweedFsContainer server = new SeaweedFsContainer();

    private final HttpClient http = HttpClient.newHttpClient();
    private final S3PlaybackStorage storage = storage(BUCKET, SeaweedFsContainer.SECRET_KEY);

    @BeforeAll
    static void prepare() {
        S3Client raw = server.rawClient();
        raw.createBucket(b -> b.bucket(BUCKET));
        raw.putObject(b -> b.bucket(BUCKET).key(KEY).contentType("video/mp4"), RequestBody.fromString("0123456789"));
    }

    private static S3PlaybackStorage storage(String bucket, String secretKey) {
        return new S3PlaybackStorage(new StorageProperties(server.endpoint().toString(), bucket,
                SeaweedFsContainer.ACCESS_KEY, secretKey, null));
    }

    private HttpResponse<String> get(String url, String range) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Range", range).build(), BodyHandlers.ofString());
    }

    @Test
    void tellsAnExistingObjectFromAMissingOne() {
        assertThat(storage.exists(KEY)).isTrue();
        assertThat(storage.exists("recordings/none.mp4")).isFalse();
    }

    @Test
    void aMissingBucketOrAWrongKeyIsNotAMissingObject() {
        assertThatThrownBy(() -> storage("nowhere", SeaweedFsContainer.SECRET_KEY).exists(KEY))
                .isInstanceOf(PlaybackStorageException.class);
        assertThatThrownBy(() -> storage(BUCKET, "wrong").exists(KEY)).isInstanceOf(PlaybackStorageException.class);
        assertThatThrownBy(() -> storage(BUCKET, "wrong").exists("recordings/none.mp4"))
                .isInstanceOf(PlaybackStorageException.class);
    }

    /** 브라우저처럼 서명에 없는 Range를 더해도 재생되고 탐색된다. */
    @Test
    void theSignedUrlPlaysWithRanges() throws Exception {
        PlaybackUrl signed = storage.sign(KEY, Duration.ofMinutes(1));

        HttpResponse<String> middle = get(signed.url(), "bytes=3-5");

        assertThat(middle.statusCode()).isEqualTo(206);
        assertThat(middle.body()).isEqualTo("345");
        assertThat(middle.headers().firstValue("Content-Type")).contains("video/mp4");
        assertThat(middle.headers().firstValue("Content-Range")).contains("bytes 3-5/10");
    }

    @Test
    void theObjectCannotBeReadWithoutTheSignature() throws Exception {
        String signed = storage.sign(KEY, Duration.ofMinutes(1)).url();
        assertThat(get(signed.substring(0, signed.indexOf('?')), "bytes=0-").statusCode()).isEqualTo(403);
        assertThat(get(signed.replace("a.mp4", "b.mp4"), "bytes=0-").statusCode()).as("다른 객체").isEqualTo(403);
    }

    /** 녹화 만료와 비교하는 값이 Storage가 보는 만료 시각과 같아야 한다(RC-D082). */
    @Test
    void theReportedTimeIsTheOneInTheSignature() {
        PlaybackUrl signed = storage.sign(KEY, Duration.ofSeconds(1234));

        Instant signedAt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX").parse(query(signed, "X-Amz-Date"),
                Instant::from);

        assertThat(query(signed, "X-Amz-Expires")).isEqualTo("1234");
        assertThat(signed.expiresAt()).isEqualTo(signedAt.plusSeconds(1234));
    }

    private static String query(PlaybackUrl signed, String name) {
        return Arrays.stream(URI.create(signed.url()).getQuery().split("&")).filter(p -> p.startsWith(name + "="))
                .map(p -> p.substring(name.length() + 1)).findFirst().orElseThrow();
    }

    @Test
    void theSignedUrlStopsWorkingAtTheReportedTime() throws Exception {
        PlaybackUrl signed = storage.sign(KEY, Duration.ofSeconds(3));
        assertThat(get(signed.url(), "bytes=0-0").statusCode()).isEqualTo(206);

        Thread.sleep(Duration.between(Instant.now(), signed.expiresAt()).plusMillis(1500).toMillis());

        assertThat(get(signed.url(), "bytes=0-0").statusCode()).isEqualTo(403);
    }
}
