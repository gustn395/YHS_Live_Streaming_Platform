package com.yhs.livestreaming.streaming.out;

import com.yhs.livestreaming.streaming.app.MediaKickResult;
import com.yhs.livestreaming.streaming.app.MediaSessionKicker;
import com.yhs.livestreaming.streaming.app.MediaSessionReader;
import com.yhs.livestreaming.streaming.app.MediaViewerCounter;
import com.yhs.livestreaming.streaming.app.PublishProperties;
import com.yhs.livestreaming.streaming.app.PublishSessionState;
import com.yhs.livestreaming.streaming.app.RepeatedFailureLog;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * MediaMTX Control API의 WebRTC 세션 조회·종료. 요청에는 Control API 비밀을 Basic으로 붙인다(ST-D019 (2)). 로그에 헤더·비밀을 남기지
 * 않고, 이 클래스는 재시도하지 않는다.
 *
 * <p>조회(ST-D015 (2), ST-D016): {@code GET /v3/webrtc/sessions/get/{id}}가 200이고 응답 {@code id}가
 * 같으며 {@code state=publish}·{@code peerConnectionEstablished=true}일 때만 송출 중이다. 세션 없음 JSON 404만 ABSENT이고, 잘못된
 * 경로(text/plain 404)·형식이 잘못된 Content-Type·그 밖의 상태 코드(비밀 불일치 401 포함)·필수 필드 누락·역직렬화 실패는 UNKNOWN,
 * 연결 실패·Timeout·5xx는 UNAVAILABLE이다(ST-D043).
 *
 * <p>목록(ST-D041 (2)): {@code GET /v3/webrtc/sessions/list}의 모든 페이지에서 같은 조건의 송출 연결만 모은다. 한 페이지라도 읽지
 * 못하거나 페이지 수가 상한을 넘으면 결과가 없다.
 *
 * <p>시청자 수(ST-D045): 같은 목록에서 {@code state=read}·{@code peerConnectionEstablished=true}·같은 경로인 세션의 서로 다른
 * 식별자 수다. 목록을 끝까지 읽지 못하면 값이 없다(부분 집계 없음, ST-D047 (4)).
 *
 * <p>경로의 송출자(ST-D044): {@code GET /v3/paths/get/live/{경로}}가 200이고 {@code ready=true}이며 송출자가 그 WebRTC 연결일 때만
 * PUBLISHING이다.
 *
 * <p>종료(ST-D038): {@code POST /v3/webrtc/sessions/kick/{id}}가 200이거나 세션 없음 JSON 404면 STOPPED, 연결 실패·Timeout·5xx는
 * RETRYABLE, 그 밖은 FAILED다. 반복되는 실패 로그는 줄인다({@link RepeatedFailureLog}).
 */
@Component
@EnableConfigurationProperties(MediaMtxProperties.class)
public class MediaMtxSessionClient implements MediaSessionReader, MediaSessionKicker, MediaViewerCounter {

    private static final Logger log = LoggerFactory.getLogger(MediaMtxSessionClient.class);
    private static final String SESSION_NOT_FOUND = "session not found";
    private static final String PATH_NOT_FOUND = "path not found";

    private static final String LOOKUP = "MediaMTX 세션 조회";
    private static final String PATH = "MediaMTX 경로 조회";
    private static final String LIST = "MediaMTX 세션 목록 조회";
    private static final String VIEWERS = "MediaMTX 시청 세션 집계";
    private static final String KICK = "MediaMTX 세션 종료";
    private static final int PAGE_SIZE = 100;
    /** 목록을 읽는 페이지 수 상한(10만 세션). 페이지 수가 계속 늘어나는 이상 응답으로 끝없이 읽지 않는다. */
    static final int MAX_PAGES = 1000;

    private final RestClient restClient;
    private final RepeatedFailureLog failures;

    public MediaMtxSessionClient(MediaMtxProperties properties, PublishProperties publish, Clock clock) {
        this.failures = new RepeatedFailureLog(log, clock);
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.apiBaseUrl().toString())
                .requestFactory(requestFactory)
                // Control API 비밀(ST-D019 (2)). MediaMTX가 action=api 인증 요청 본문의 user·password로 Spring에 넘긴다
                .defaultHeaders(headers -> headers.setBasicAuth(PublishProperties.CONTROL_API_USER, publish.apiSecret(),
                        StandardCharsets.UTF_8))
                .build();
    }

    @Override
    public PublishSessionState findPublishSession(UUID connectionId) {
        try {
            return restClient.get()
                    .uri("/v3/webrtc/sessions/get/{id}", connectionId)
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        boolean json = isJson(response.getHeaders());
                        if (code == HttpStatus.OK.value() && json) {
                            return judge(response.bodyTo(SessionResponse.class), connectionId);
                        }
                        if (code == HttpStatus.NOT_FOUND.value() && json
                                && isSessionNotFound(response.bodyTo(ErrorResponse.class))) {
                            failures.recovered(LOOKUP);
                            return PublishSessionState.ABSENT;
                        }
                        failures.failed(LOOKUP, "status=" + code + ", json=" + json);
                        return code >= 500 ? PublishSessionState.UNAVAILABLE : PublishSessionState.UNKNOWN;
                    });
        } catch (RestClientException ex) {
            failures.failed(LOOKUP, causeOf(ex));
            return isCommunicationFailure(ex) ? PublishSessionState.UNAVAILABLE : PublishSessionState.UNKNOWN;
        }
    }

    @Override
    public PublishSessionState findPathPublisher(String streamPathId, UUID connectionId) {
        try {
            return restClient.get()
                    .uri("/v3/paths/get/live/{path}", streamPathId)
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        boolean json = isJson(response.getHeaders());
                        if (code == HttpStatus.OK.value() && json) {
                            PathResponse body = response.bodyTo(PathResponse.class);
                            failures.recovered(PATH);
                            return body != null && body.isPublishedBy(connectionId)
                                    ? PublishSessionState.PUBLISHING : PublishSessionState.UNKNOWN;
                        }
                        if (code == HttpStatus.NOT_FOUND.value() && json
                                && hasError(response.bodyTo(ErrorResponse.class), PATH_NOT_FOUND)) {
                            failures.recovered(PATH);
                            return PublishSessionState.UNKNOWN;
                        }
                        failures.failed(PATH, "status=" + code + ", json=" + json);
                        return code >= 500 ? PublishSessionState.UNAVAILABLE : PublishSessionState.UNKNOWN;
                    });
        } catch (RestClientException ex) {
            failures.failed(PATH, causeOf(ex));
            return isCommunicationFailure(ex) ? PublishSessionState.UNAVAILABLE : PublishSessionState.UNKNOWN;
        }
    }

    @Override
    public Optional<List<UUID>> findPublishingConnections() {
        // 읽는 동안 세션이 사라지면 페이지 경계가 밀려 같은 세션이 두 번 나오거나 빠질 수 있다. 빠진 것은 다음 주기에 본다
        Set<UUID> publishing = new LinkedHashSet<>();
        return collectAll(LIST, session -> true, MediaMtxSessionClient::isEstablishedPublisher, publishing)
                ? Optional.of(List.copyOf(publishing)) : Optional.empty();
    }

    @Override
    public OptionalInt countViewers(String streamPathId) {
        // 같은 세션이 페이지 경계 밀림으로 두 번 나와도 한 번만 센다(ST-D045)
        String path = "live/" + streamPathId;
        Set<UUID> viewers = new HashSet<>();
        // 시청 세션에 path가 없으면 어느 경로인지 알 수 없어 응답 이상이다
        return collectAll(VIEWERS, session -> !"read".equals(session.state()) || session.path() != null,
                session -> isEstablishedViewer(session) && path.equals(session.path()), viewers)
                ? OptionalInt.of(viewers.size()) : OptionalInt.empty();
    }

    /**
     * 세션 목록의 모든 페이지에서 조건에 맞는 연결 식별자를 모은다. 한 페이지라도 읽지 못하거나, 응답이 이상하거나, 페이지 수가
     * {@link #MAX_PAGES}를 넘으면 false다(부분 결과를 쓰지 않는다).
     */
    private boolean collectAll(String operation, Predicate<SessionResponse> wellFormed, Predicate<SessionResponse> wanted,
                               Set<UUID> ids) {
        for (int page = 0, pageCount = 1; page < pageCount; page++) {
            if (page >= MAX_PAGES) {
                failures.failed(operation, "페이지 수 상한 초과");
                return false;
            }
            Optional<SessionPage> read = readPage(operation, page);
            if (read.isEmpty() || !collect(operation, read.get(), wellFormed, wanted, ids)) {
                return false;
            }
            pageCount = read.get().pageCount();
        }
        failures.recovered(operation);
        return true;
    }

    private Optional<SessionPage> readPage(String operation, int page) {
        try {
            return restClient.get()
                    .uri("/v3/webrtc/sessions/list?itemsPerPage={size}&page={page}", PAGE_SIZE, page)
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        boolean json = isJson(response.getHeaders());
                        if (code == HttpStatus.OK.value() && json) {
                            return Optional.ofNullable(response.bodyTo(SessionPage.class));
                        }
                        failures.failed(operation, "status=" + code + ", json=" + json);
                        return Optional.empty();
                    });
        } catch (RestClientException ex) {
            failures.failed(operation, causeOf(ex));
            return Optional.empty();
        }
    }

    /**
     * 조건에 맞는 연결만 모은다. 공통 필수 필드나 {@code wellFormed}가 요구하는 필드가 없거나, 페이지 수가 음수거나, 식별자가 UUID가 아니면
     * 응답 이상이라 false다.
     */
    private boolean collect(String operation, SessionPage page, Predicate<SessionResponse> wellFormed,
                            Predicate<SessionResponse> wanted, Set<UUID> ids) {
        if (page.pageCount() == null || page.pageCount() < 0 || page.items() == null || page.items().stream().anyMatch(
                item -> item == null || item.state() == null || item.peerConnectionEstablished() == null
                        || !wellFormed.test(item))) {
            failures.failed(operation, "필수 필드 없음");
            return false;
        }
        for (SessionResponse item : page.items()) {
            if (!wanted.test(item)) {
                continue;
            }
            Optional<UUID> id = canonicalUuid(item.id());
            if (id.isEmpty()) {
                failures.failed(operation, "식별자 형식 오류");
                return false;
            }
            ids.add(id.get());
        }
        return true;
    }

    @Override
    public MediaKickResult kick(UUID connectionId) {
        try {
            return restClient.post()
                    .uri("/v3/webrtc/sessions/kick/{id}", connectionId)
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        boolean json = isJson(response.getHeaders());
                        if (code == HttpStatus.OK.value() || code == HttpStatus.NOT_FOUND.value() && json
                                && isSessionNotFound(response.bodyTo(ErrorResponse.class))) {
                            failures.recovered(KICK);
                            return MediaKickResult.STOPPED;
                        }
                        failures.failed(KICK, "status=" + code + ", json=" + json);
                        return code >= 500 ? MediaKickResult.RETRYABLE : MediaKickResult.FAILED;
                    });
        } catch (RestClientException ex) {
            failures.failed(KICK, causeOf(ex));
            return isCommunicationFailure(ex) ? MediaKickResult.RETRYABLE : MediaKickResult.FAILED;
        }
    }

    /** 연결 실패·Timeout(본문을 읽다 끊긴 것 포함)이면 true, 역직렬화 실패면 false다. */
    private static boolean isCommunicationFailure(RestClientException ex) {
        return ex instanceof ResourceAccessException
                || NestedExceptionUtils.getMostSpecificCause(ex) instanceof IOException;
    }

    private static boolean isSessionNotFound(ErrorResponse error) {
        return hasError(error, SESSION_NOT_FOUND);
    }

    private static boolean hasError(ErrorResponse response, String error) {
        return response != null && error.equals(response.error());
    }

    /** Content-Type이 JSON인지. 형식이 잘못된 Content-Type은 JSON이 아닌 것으로 보아 판정 불가 경로로 보낸다. */
    private static boolean isJson(HttpHeaders headers) {
        try {
            return MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType());
        } catch (InvalidMediaTypeException ex) {
            return false;
        }
    }

    /** 예외 메시지에는 식별자가 든 요청 URL이 있어 원인 클래스 이름만 남긴다. */
    private static String causeOf(Throwable ex) {
        return "cause=" + NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName();
    }

    private PublishSessionState judge(SessionResponse body, UUID connectionId) {
        if (body == null || body.id() == null || body.state() == null || body.peerConnectionEstablished() == null) {
            failures.failed(LOOKUP, "필수 필드 없음");
            return PublishSessionState.UNKNOWN;
        }
        if (!connectionId.toString().equalsIgnoreCase(body.id())) {
            failures.failed(LOOKUP, "id 불일치");
            return PublishSessionState.UNKNOWN;
        }
        failures.recovered(LOOKUP);
        if (isEstablishedPublisher(body)) {
            return PublishSessionState.PUBLISHING;
        }
        // 연결 미성립 송출 세션·시청 세션은 판정할 수 없는 상태다(ST-D015 (2))
        return PublishSessionState.UNKNOWN;
    }

    private static boolean isEstablishedPublisher(SessionResponse session) {
        return "publish".equals(session.state()) && session.peerConnectionEstablished();
    }

    private static boolean isEstablishedViewer(SessionResponse session) {
        return "read".equals(session.state()) && session.peerConnectionEstablished();
    }

    private static Optional<UUID> canonicalUuid(String value) {
        try {
            return Optional.ofNullable(value).map(UUID::fromString).filter(id -> id.toString().equalsIgnoreCase(value));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /** v1.21.4 {@code APIWebRTCSessionList} 중 쓰는 필드만. */
    record SessionPage(Integer pageCount, List<SessionResponse> items) {
    }

    /** v1.21.4 {@code APIWebRTCSession} 중 판정에 쓰는 필드만. */
    record SessionResponse(String id, String state, Boolean peerConnectionEstablished, String path) {
    }

    /** v1.21.4 {@code APIPath} 중 쓰는 필드만. */
    record PathResponse(Boolean ready, Source source) {

        /** 경로의 현재 송출자. */
        record Source(String type, String id) {
        }

        boolean isPublishedBy(UUID connectionId) {
            return Boolean.TRUE.equals(ready) && source != null && "webRTCSession".equals(source.type())
                    && connectionId.toString().equalsIgnoreCase(source.id());
        }
    }

    /** v1.21.4 오류 응답 {@code {"status":"error","error":"..."}} 중 판정에 쓰는 {@code error}만. */
    record ErrorResponse(String error) {
    }
}
