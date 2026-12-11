package com.yhs.livestreaming.streaming.out;

import com.yhs.livestreaming.streaming.app.MediaKickResult;
import com.yhs.livestreaming.streaming.app.MediaSessionKicker;
import com.yhs.livestreaming.streaming.app.MediaSessionReader;
import com.yhs.livestreaming.streaming.app.PublishProperties;
import com.yhs.livestreaming.streaming.app.PublishSessionState;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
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
 * 경로(text/plain 404)·형식이 잘못된 Content-Type·그 밖의 상태 코드(비밀 불일치 401 포함)·필수 필드 누락·역직렬화 실패·Timeout·통신 실패는
 * UNKNOWN이다.
 *
 * <p>종료(ST-D038): {@code POST /v3/webrtc/sessions/kick/{id}}가 200이거나 세션 없음 JSON 404면 STOPPED, 연결 실패·Timeout·5xx는
 * RETRYABLE, 그 밖은 FAILED다.
 */
@Component
@EnableConfigurationProperties(MediaMtxProperties.class)
public class MediaMtxSessionClient implements MediaSessionReader, MediaSessionKicker {

    private static final Logger log = LoggerFactory.getLogger(MediaMtxSessionClient.class);
    private static final String SESSION_NOT_FOUND = "session not found";

    private final RestClient restClient;

    public MediaMtxSessionClient(MediaMtxProperties properties, PublishProperties publish) {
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
                        try {
                            if (code == HttpStatus.OK.value() && json) {
                                return judge(response.bodyTo(SessionResponse.class), connectionId);
                            }
                            if (code == HttpStatus.NOT_FOUND.value() && json) {
                                if (isSessionNotFound(response.bodyTo(ErrorResponse.class))) {
                                    return PublishSessionState.ABSENT;
                                }
                            }
                        } catch (RestClientException ex) {
                            // 응답 역직렬화 실패
                            log.warn("MediaMTX 세션 조회 응답 읽기 실패: status={}, cause={}", code, mostSpecificCause(ex));
                            return PublishSessionState.UNKNOWN;
                        }
                        log.warn("MediaMTX 세션 조회 응답 판정 불가: status={}, json={}", code, json);
                        return PublishSessionState.UNKNOWN;
                    });
        } catch (RestClientException ex) {
            // 통신 실패·Timeout(ResourceAccessException). 메시지에 요청 URL이 들어가므로 원인 클래스 이름만 남긴다
            log.warn("MediaMTX 세션 조회 실패: cause={}", mostSpecificCause(ex));
            return PublishSessionState.UNKNOWN;
        }
    }

    @Override
    public MediaKickResult kick(UUID connectionId) {
        try {
            return restClient.post()
                    .uri("/v3/webrtc/sessions/kick/{id}", connectionId)
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        boolean json = isJson(response.getHeaders());
                        if (code == HttpStatus.OK.value()) {
                            return MediaKickResult.STOPPED;
                        }
                        if (code == HttpStatus.NOT_FOUND.value() && json
                                && isSessionNotFound(response.bodyTo(ErrorResponse.class))) {
                            return MediaKickResult.STOPPED;
                        }
                        log.warn("MediaMTX 세션 종료 거부: status={}, json={}", code, json);
                        return code >= 500 ? MediaKickResult.RETRYABLE : MediaKickResult.FAILED;
                    });
        } catch (RestClientException ex) {
            // 통신 실패·Timeout(본문을 읽다 끊긴 것 포함)과 역직렬화 실패. 메시지에 요청 URL이 들어가므로 원인 클래스 이름만 남긴다
            log.warn("MediaMTX 세션 종료 실패: cause={}", mostSpecificCause(ex));
            return ex instanceof ResourceAccessException
                    || NestedExceptionUtils.getMostSpecificCause(ex) instanceof IOException
                    ? MediaKickResult.RETRYABLE : MediaKickResult.FAILED;
        }
    }

    private static boolean isSessionNotFound(ErrorResponse error) {
        return error != null && SESSION_NOT_FOUND.equals(error.error());
    }

    /** Content-Type이 JSON인지. 형식이 잘못된 Content-Type은 JSON이 아닌 것으로 보아 판정 불가 경로로 보낸다. */
    private static boolean isJson(HttpHeaders headers) {
        try {
            return MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType());
        } catch (InvalidMediaTypeException ex) {
            return false;
        }
    }

    private static String mostSpecificCause(Throwable ex) {
        return NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName();
    }

    private static PublishSessionState judge(SessionResponse body, UUID connectionId) {
        if (body == null || body.id() == null || body.state() == null || body.peerConnectionEstablished() == null) {
            log.warn("MediaMTX 세션 조회 응답에 필수 필드가 없음: status=200");
            return PublishSessionState.UNKNOWN;
        }
        if (!connectionId.toString().equalsIgnoreCase(body.id())) {
            log.warn("MediaMTX 세션 조회 응답 id 불일치: status=200");
            return PublishSessionState.UNKNOWN;
        }
        if ("publish".equals(body.state()) && body.peerConnectionEstablished()) {
            return PublishSessionState.PUBLISHING;
        }
        // 연결 미성립 송출 세션·시청 세션은 판정할 수 없는 상태다(ST-D015 (2))
        return PublishSessionState.UNKNOWN;
    }

    /** v1.21.4 {@code APIWebRTCSession} 중 판정에 쓰는 필드만. */
    record SessionResponse(String id, String state, Boolean peerConnectionEstablished) {
    }

    /** v1.21.4 오류 응답 {@code {"status":"error","error":"..."}} 중 판정에 쓰는 {@code error}만. */
    record ErrorResponse(String error) {
    }
}
