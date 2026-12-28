package com.yhs.livestreaming.recording.app;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 녹화 수집 설정. 비밀이 없거나 형식이 틀리거나 서로 같으면, 또는 디스크 기준의 순서가 틀리면 기동에 실패한다(RC-D028·RC-D030 (2)).
 * 오류 메시지와 {@link #toString()}에는 비밀 값을 넣지 않는다.
 *
 * @param hookSecret          MediaMTX 녹화 Hook → Spring 비밀({@code RECORDING_MEDIAMTX_HOOK_SECRET})
 * @param streamingHookSecret 비교에만 쓰는 Streaming Hook 비밀. 같은 값이면 두 Hook이 서로 인증되므로 거부한다
 * @param controlApiSecret    Control API 비밀. Streaming과 같은 값을 쓴다(RC-D028 (4))
 * @param root                녹화 루트({@code RECORDING_ROOT}). 없으면 용량 조회 실패로 다룬다
 */
@ConfigurationProperties("recording")
public record RecordingProperties(String hookSecret, String streamingHookSecret, String controlApiSecret, Path root,
                                  URI controlApiBaseUrl, Duration connectTimeout, Duration readTimeout,
                                  Long admissionThresholdBytes, Long stopThresholdBytes, Duration unknownStopAfter,
                                  Duration maxDuration, Long maxBytes) {

    /** 녹화 Hook이 보내는 Basic 사용자 이름. */
    public static final String HOOK_USER = "mediamtx-recording";
    /** Control API 호출에 보내는 Basic 사용자 이름. Streaming의 인증 판정이 이 값을 확인한다. */
    public static final String CONTROL_API_USER = "yhs-backend";

    private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{32,256}");

    public RecordingProperties {
        requireSecret(hookSecret, "recording.hook-secret");
        requireSecret(streamingHookSecret, "recording.streaming-hook-secret");
        requireSecret(controlApiSecret, "recording.control-api-secret");
        if (hookSecret.equals(streamingHookSecret)) {
            throw new IllegalArgumentException("recording.hook-secret은 Streaming Hook 비밀과 다른 값이어야 한다");
        }
        if (hookSecret.equals(controlApiSecret)) {
            throw new IllegalArgumentException("recording.hook-secret은 Control API 비밀과 다른 값이어야 한다");
        }
        if (root != null && root.toString().isBlank()) {
            root = null;
        }
        if (root != null && !root.isAbsolute()) {
            throw new IllegalArgumentException("recording.root는 절대 경로여야 한다");
        }
        controlApiBaseUrl = controlApiBaseUrl == null ? URI.create("http://127.0.0.1:9997") : controlApiBaseUrl;
        if (controlApiBaseUrl.getHost() == null || !("http".equalsIgnoreCase(controlApiBaseUrl.getScheme())
                || "https".equalsIgnoreCase(controlApiBaseUrl.getScheme()))) {
            throw new IllegalArgumentException("recording.control-api-base-url은 호스트가 있는 http(s) 주소여야 한다");
        }
        connectTimeout = positive(connectTimeout, Duration.ofSeconds(1), "recording.connect-timeout");
        readTimeout = positive(readTimeout, Duration.ofSeconds(2), "recording.read-timeout");
        admissionThresholdBytes = admissionThresholdBytes == null ? 20_000_000_000L : admissionThresholdBytes;
        stopThresholdBytes = stopThresholdBytes == null ? 10_000_000_000L : stopThresholdBytes;
        if (stopThresholdBytes <= 0 || admissionThresholdBytes <= stopThresholdBytes) {
            throw new IllegalArgumentException(
                    "recording.admission-threshold-bytes > recording.stop-threshold-bytes > 0이어야 한다");
        }
        unknownStopAfter = positive(unknownStopAfter, Duration.ofMinutes(5), "recording.unknown-stop-after");
        maxDuration = positive(maxDuration, Duration.ofHours(3), "recording.max-duration");
        maxBytes = maxBytes == null ? 4_000_000_000L : maxBytes;
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("recording.max-bytes는 0보다 커야 한다");
        }
    }

    private static Duration positive(Duration value, Duration defaultValue, String name) {
        Duration result = value == null ? defaultValue : value;
        if (result.isZero() || result.isNegative()) {
            throw new IllegalArgumentException(name + "은 0보다 커야 한다");
        }
        return result;
    }

    private static void requireSecret(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + "이 없다(기본값 없음, 환경변수로 설정)");
        }
        if (!SECRET.matcher(value).matches()) {
            throw new IllegalArgumentException(name + "은 32~256자 영숫자·-·_여야 한다");
        }
    }

    @Override
    public String toString() {
        return "RecordingProperties[hookSecret=***, streamingHookSecret=***, controlApiSecret=***, root=" + root
                + ", controlApiBaseUrl=" + controlApiBaseUrl + ", connectTimeout=" + connectTimeout + ", readTimeout="
                + readTimeout + ", admissionThresholdBytes=" + admissionThresholdBytes + ", stopThresholdBytes="
                + stopThresholdBytes + ", unknownStopAfter=" + unknownStopAfter + ", maxDuration=" + maxDuration
                + ", maxBytes=" + maxBytes + "]";
    }
}
