package com.yhs.livestreaming.recording.out;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** 로컬 Storage(SeaweedFS). 키는 실행할 때마다 새로 만든다. */
class SeaweedFsContainer extends GenericContainer<SeaweedFsContainer> {

    static final String ACCESS_KEY = "test" + UUID.randomUUID().toString().replace("-", "");
    static final String SECRET_KEY = "test" + UUID.randomUUID().toString().replace("-", "");

    SeaweedFsContainer() {
        super("chrislusf/seaweedfs:4.59");
        withEnv("AWS_ACCESS_KEY_ID", ACCESS_KEY);
        withEnv("AWS_SECRET_ACCESS_KEY", SECRET_KEY);
        withCommand("server", "-dir=/data", "-ip.bind=0.0.0.0", "-s3", "-s3.port=8333", "-volume.max=20",
                "-master.volumeSizeLimitMB=1024");
        withExposedPorts(8333);
        waitingFor(Wait.forHttp("/").forPort(8333).forStatusCodeMatching(code -> code < 500)
                .withStartupTimeout(Duration.ofMinutes(2)));
    }

    URI endpoint() {
        return URI.create("http://" + getHost() + ":" + getMappedPort(8333));
    }

    /** 운영 코드를 거치지 않고 Storage의 실제 상태를 보고 바꾸는 클라이언트. */
    S3Client rawClient() {
        return S3Client.builder().endpointOverride(endpoint()).region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
                .httpClient(UrlConnectionHttpClient.create())
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .serviceConfiguration(s3 -> s3.pathStyleAccessEnabled(true).chunkedEncodingEnabled(false))
                .build();
    }
}
