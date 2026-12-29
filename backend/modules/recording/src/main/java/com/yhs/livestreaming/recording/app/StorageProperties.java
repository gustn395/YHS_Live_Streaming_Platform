package com.yhs.livestreaming.recording.app;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 다시보기 Storage 설정(RC-D053 (4)·RC-D055). 없거나 잘못돼도 Backend는 기동하고 업로드만 멈추므로 여기서 예외를 던지지 않는다. 키는
 * 환경변수로만 받는다.
 *
 * @param endpoint                S3 호환 주소({@code RECORDING_STORAGE_ENDPOINT})
 * @param admissionThresholdBytes 집계 용량이 이 값 이상이면 신규 녹화를 제한한다. 기본 10GB(10진)
 */
@ConfigurationProperties("recording.storage")
public record StorageProperties(String endpoint, String bucket, String accessKey, String secretKey,
                                Long admissionThresholdBytes) {

    public StorageProperties {
        admissionThresholdBytes = admissionThresholdBytes == null ? 10_000_000_000L : admissionThresholdBytes;
        if (admissionThresholdBytes <= 0) {
            throw new IllegalArgumentException("recording.storage.admission-threshold-bytes는 0보다 커야 한다");
        }
    }

    public boolean isEmpty() {
        return isBlank(endpoint) && isBlank(bucket) && isBlank(accessKey) && isBlank(secretKey);
    }

    /** 쓸 수 없는 설정의 이름. 값은 넣지 않는다. 비어 있으면 모두 맞다. */
    public List<String> problems() {
        Map<String, Boolean> valid = new LinkedHashMap<>();
        valid.put("endpoint", isEndpoint(endpoint));
        valid.put("bucket", bucket != null && bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"));
        valid.put("access-key", !isBlank(accessKey));
        valid.put("secret-key", !isBlank(secretKey));
        return valid.entrySet().stream().filter(entry -> !entry.getValue()).map(Map.Entry::getKey).toList();
    }

    private static boolean isEndpoint(String value) {
        if (isBlank(value)) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme())) && uri.getUserInfo() == null
                    && uri.getQuery() == null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public String toString() {
        return "StorageProperties[endpoint=" + endpoint + ", bucket=" + bucket + ", accessKey=***, secretKey=***"
                + ", admissionThresholdBytes=" + admissionThresholdBytes + "]";
    }
}
