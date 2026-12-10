package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.streaming.app.PublishAuthorizationService;
import com.yhs.livestreaming.streaming.in.dto.MediaMtxAuthBody;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * MediaMTX 외부 HTTP 인증({@code authMethod: http})을 받는 내부 엔드포인트(ST-D019·ST-D020·ST-D021). 인증 요청 비밀은 전용 보안 체인이
 * 먼저 검사한다({@link MediaMtxAuthSecurityConfig}). 허용 204, 거부 403이고 본문이 없다(MediaMTX는 2xx만 허용으로 본다). 공개 API가
 * 아니라 API 문서에 싣지 않는다.
 */
@Hidden
@RestController
class MediaMtxAuthController {

    static final String PATH = "/internal/streaming/mediamtx/auth";

    private final PublishAuthorizationService authorization;

    MediaMtxAuthController(PublishAuthorizationService authorization) {
        this.authorization = authorization;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> authorize(@RequestBody MediaMtxAuthBody body) {
        return authorization.authorize(body.toRequest()).allowed()
                ? ResponseEntity.noContent().build()
                : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
}
