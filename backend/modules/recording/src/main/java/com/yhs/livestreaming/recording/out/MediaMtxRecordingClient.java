package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.ControlResult;
import com.yhs.livestreaming.recording.app.MediaClock;
import com.yhs.livestreaming.recording.app.MediaPath;
import com.yhs.livestreaming.recording.app.MediaPath.State;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.app.PathListing;
import com.yhs.livestreaming.recording.app.RecordingMediaControl;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * MediaMTX v1.21.4 Control API의 녹화 중지(RC-D025). 방송 경로와 이름이 같은 명시적 설정을 더해 그 방송의 녹화만 끈다.
 *
 * <p>{@code add}만 쓰고 {@code replace}·{@code patch}는 쓰지 않는다. {@code replace}는 이미 있는 설정을 통째로 바꾸고, 녹화 외의 값까지
 * 달라지면 MediaMTX가 경로를 다시 만들어 송출이 끊긴다(실측). {@code add}는 이미 있으면 거부하므로 남의 설정을 덮지 않는다.
 *
 * <p>더한 설정의 나머지 값은 {@code pathDefaults}에서 온다. 그래서 mediamtx.yml은 공통 값을 {@code pathDefaults}에만 두어야 한다.
 * 지울 때는 {@code pathDefaults}와 {@code name}·{@code record}만 다른 설정을 우리 것으로 본다.
 *
 * <p>로그에 비밀·경로 식별자를 남기지 않고, 이 클래스는 재시도하지 않는다.
 */
@Component
public class MediaMtxRecordingClient implements RecordingMediaControl {

    private static final Logger log = LoggerFactory.getLogger(MediaMtxRecordingClient.class);

    private static final String CONFIG_NOT_FOUND = "path configuration not found";
    private static final String PATH_NOT_FOUND = "path not found";
    private static final String ALREADY_EXISTS = "path already exists";
    private static final Set<String> UNSUPPORTED = Set.of("AV1", "VP9", "VP8", "H265", "MPEG-4 Video",
            "MPEG-1/2 Video", "M-JPEG");
    /** 녹화할 수 있는 음성 트랙 이름(fMP4). */
    private static final Set<String> AUDIO = Set.of("Opus", "MPEG-4 Audio", "MPEG-4 Audio LATM",
            "MPEG-1/2 Audio", "AC3", "G711", "LPCM");
    /** 동시 송출 목표 50개보다 넉넉해 보통 한 번에 다 읽는다. */
    private static final int PAGE_SIZE = 1000;
    private static final int MAX_PAGES = 20;
    private static final Set<String> OWN_DIFFERENCES = Set.of("name", "record");
    private static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() {
    };

    /** 응답 상태와 JSON 본문. 통신에 실패했거나 5xx면 outage다. */
    private record Answer(int status, Map<String, Object> body, boolean outage, Instant date) {

        boolean isOk() {
            return status == 200 && body != null;
        }

        boolean isError(int code, String error) {
            return status == code && body != null && error.equals(body.get("error"));
        }

        ControlResult failure() {
            return outage ? ControlResult.UNAVAILABLE : ControlResult.FAILED;
        }
    }

    private final RestClient restClient;
    private final MediaClock mediaClock;

    public MediaMtxRecordingClient(RecordingProperties properties, MediaClock mediaClock) {
        this.mediaClock = mediaClock;
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.controlApiBaseUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setBasicAuth(RecordingProperties.CONTROL_API_USER,
                        properties.controlApiSecret(), StandardCharsets.UTF_8))
                .build();
    }

    @Override
    public MediaPath findPath(String streamPathId) {
        Answer answer = send(HttpMethod.GET, "/v3/paths/get/" + pathOf(streamPathId), null);
        if (answer.isError(404, PATH_NOT_FOUND)) {
            return MediaPath.of(State.IDLE);
        }
        if (!answer.isOk()) {
            return MediaPath.of(answer.outage() ? State.UNAVAILABLE : State.UNKNOWN);
        }
        Object available = answer.body().get("available");
        if (Boolean.FALSE.equals(available)) {
            return MediaPath.of(State.IDLE);
        }
        if (Boolean.TRUE.equals(available) && answer.body().get("source") instanceof Map<?, ?> source
                && source.get("id") instanceof String id
                && answer.body().get("availableTime") instanceof String availableTime) {
            try {
                return MediaPath.publishing(id, Instant.parse(availableTime), codecOf(answer.body().get("tracks")));
            } catch (DateTimeParseException ex) {
                return MediaPath.of(State.UNKNOWN);
            }
        }
        return MediaPath.of(State.UNKNOWN);
    }

    @Override
    public Optional<PathListing> listPaths() {
        Map<String, Sighting> publishing = new HashMap<>();
        Set<String> unknown = new HashSet<>();
        Set<String> names = new HashSet<>();
        Instant observedAt = null;
        Object total = null;
        boolean foreign = false;
        int pages = 1;
        for (int page = 0; page < pages; page++) {
            Answer answer = send(HttpMethod.GET, "/v3/paths/list?itemsPerPage=" + PAGE_SIZE + "&page=" + page, null);
            if (!answer.isOk() || answer.date() == null || !(answer.body().get("itemCount") instanceof Integer count)
                    || !(answer.body().get("pageCount") instanceof Integer pageCount) || pageCount > MAX_PAGES
                    || !(answer.body().get("items") instanceof List<?> items) || total != null && !total.equals(count)) {
                return Optional.empty();
            }
            total = count;
            pages = pageCount;
            observedAt = observedAt == null ? answer.date() : observedAt;
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> path) || !(path.get("name") instanceof String name) || !names.add(name)) {
                    return Optional.empty(); // 읽는 사이 순서가 밀려 다른 경로가 빠졌을 수 있다
                }
                Optional<String> streamPathId = streamPathIdOf(name);
                if (Boolean.FALSE.equals(path.get("available"))) {
                    continue;
                }
                if (streamPathId.isEmpty()) {
                    foreign = true;
                } else {
                    addPath(streamPathId.get(), path, observedAt, publishing, unknown);
                }
            }
        }
        if (!Integer.valueOf(names.size()).equals(total)) {
            return Optional.empty();
        }
        // 목록보다 먼저 읽으면 그 사이의 재시작을 송출 종료로 잘못 본다
        Answer info = send(HttpMethod.GET, "/v3/info", null);
        Optional<Instant> startedAt = info.isOk() ? instantOf(info.body().get("started")) : Optional.empty();
        if (startedAt.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new PathListing(observedAt, startedAt.get(), publishing, unknown, foreign));
    }

    private static Optional<String> streamPathIdOf(String name) {
        String prefix = RecordingFile.LIVE_DIRECTORY + "/";
        return name.startsWith(prefix) && RecordingFile.isStreamPathId(name.substring(prefix.length()))
                ? Optional.of(name.substring(prefix.length())) : Optional.empty();
    }

    private static void addPath(String streamPathId, Map<?, ?> path, Instant observedAt, Map<String, Sighting> publishing,
                                Set<String> unknown) {
        Optional<Instant> availableAt = instantOf(path.get("availableTime"));
        if (Boolean.TRUE.equals(path.get("available")) && availableAt.isPresent()
                && path.get("source") instanceof Map<?, ?> source && source.get("id") instanceof String id
                && id.length() <= 64 && path.get("tracks") instanceof List<?> tracks
                && path.get("inboundBytes") instanceof Number bytes && bytes.longValue() >= 0) {
            publishing.put(streamPathId, new Sighting(id, availableAt.get(), tracks.stream().anyMatch(AUDIO::contains),
                    bytes.longValue(), observedAt));
        } else {
            unknown.add(streamPathId);
        }
    }

    private static Optional<Instant> instantOf(Object value) {
        try {
            return value instanceof String text ? Optional.of(Instant.parse(text)) : Optional.empty();
        } catch (DateTimeParseException ex) {
            return Optional.empty();
        }
    }

    /** 영상 트랙을 하나도 알아보지 못하면(음성만·새 이름) 미확정이다. 그것만으로 녹화를 막지 않는다(RC-D032 (3)). */
    private static VideoCodec codecOf(Object tracks) {
        if (!(tracks instanceof List<?> names)) {
            return VideoCodec.UNDETERMINED;
        }
        if (names.stream().anyMatch(UNSUPPORTED::contains)) {
            return VideoCodec.UNSUPPORTED;
        }
        return names.contains("H264") ? VideoCodec.H264 : VideoCodec.UNDETERMINED;
    }

    @Override
    public boolean sampleClock() {
        return !send(HttpMethod.GET, "/v3/config/pathdefaults/get", null).outage();
    }

    @Override
    public boolean hasStop(String streamPathId) {
        return judgeExisting(send(HttpMethod.GET, "/v3/config/paths/get/" + pathOf(streamPathId), null))
                == ControlResult.DONE;
    }

    @Override
    public ControlResult ensureStopped(String streamPathId) {
        String path = pathOf(streamPathId);
        Answer existing = send(HttpMethod.GET, "/v3/config/paths/get/" + path, null);
        if (!existing.isError(404, CONFIG_NOT_FOUND)) {
            return judgeExisting(existing);
        }
        // 그 사이 다른 설정이 생겼으면 400으로 거부된다. 다음 회차에 다시 본다
        Answer added = add(path);
        return added.status() == 200 ? ControlResult.DONE : added.failure();
    }

    @Override
    public ControlResult addStop(String streamPathId) {
        String path = pathOf(streamPathId);
        Answer added = add(path);
        if (added.status() == 200) {
            return ControlResult.DONE;
        }
        if (!added.isError(400, ALREADY_EXISTS)) {
            return added.failure();
        }
        // 앞선 요청이 응답만 잃었거나 다른 설정이 있다. 거부된 add는 아무것도 바꾸지 않는다
        return judgeExisting(send(HttpMethod.GET, "/v3/config/paths/get/" + path, null));
    }

    private Answer add(String path) {
        return send(HttpMethod.POST, "/v3/config/paths/add/" + path, Map.of("record", false));
    }

    private static ControlResult judgeExisting(Answer existing) {
        if (!existing.isOk()) {
            return existing.failure();
        }
        return Boolean.FALSE.equals(existing.body().get("record")) ? ControlResult.DONE : ControlResult.FOREIGN;
    }

    @Override
    public ControlResult removeStop(String streamPathId) {
        String path = pathOf(streamPathId);
        Answer existing = send(HttpMethod.GET, "/v3/config/paths/get/" + path, null);
        if (existing.isError(404, CONFIG_NOT_FOUND)) {
            return ControlResult.DONE;
        }
        if (!existing.isOk()) {
            return existing.failure();
        }
        Answer defaults = send(HttpMethod.GET, "/v3/config/pathdefaults/get", null);
        if (!defaults.isOk()) {
            return defaults.failure();
        }
        if (!Boolean.FALSE.equals(existing.body().get("record"))
                || !common(existing.body()).equals(common(defaults.body()))) {
            return ControlResult.FOREIGN;
        }
        Answer deleted = send(HttpMethod.DELETE, "/v3/config/paths/delete/" + path, null);
        return deleted.status() == 200 || deleted.isError(404, PATH_NOT_FOUND) ? ControlResult.DONE : deleted.failure();
    }

    private static Map<String, Object> common(Map<String, Object> config) {
        Map<String, Object> common = new HashMap<>(config);
        common.keySet().removeAll(OWN_DIFFERENCES);
        return common;
    }

    private static String pathOf(String streamPathId) {
        return RecordingFile.directoryOf(streamPathId);
    }

    /** 응답을 만든 MediaMTX의 시각을 넘기고 돌려준다. 없거나 형식이 다르면 재지 않은 것으로 두고 null이다. */
    private Instant recordClock(String date, long sentAt) {
        long receivedAt = mediaClock.now();
        if (date == null) {
            return null;
        }
        try {
            Instant answeredAt = DateTimeFormatter.RFC_1123_DATE_TIME.parse(date, Instant::from);
            mediaClock.record(answeredAt, sentAt, receivedAt);
            return answeredAt;
        } catch (DateTimeParseException ex) {
            log.debug("MediaMTX 응답의 Date를 해석하지 못했다");
            return null;
        }
    }

    private Answer send(HttpMethod method, String uri, Object body) {
        try {
            RestClient.RequestBodySpec request = restClient.method(method).uri(uri);
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).body(body);
            }
            long sentAt = mediaClock.now();
            return request.exchange((sent, response) -> {
                Instant date = recordClock(response.getHeaders().getFirst(HttpHeaders.DATE), sentAt);
                int status = response.getStatusCode().value();
                return new Answer(status, response.bodyTo(JSON), status >= 500, date);
            });
        } catch (RestClientException ex) {
            // 예외 메시지에는 경로가 든 URL이 있어 원인 클래스 이름만 남긴다
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(ex);
            log.debug("MediaMTX Control API 호출 실패: cause={}", cause.getClass().getName());
            return new Answer(0, null, ex instanceof ResourceAccessException || cause instanceof IOException, null);
        }
    }
}
