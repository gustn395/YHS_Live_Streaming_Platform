package com.yhs.livestreaming.streaming.in.dto;

import com.yhs.livestreaming.streaming.app.MediaMtxAuthRequest;

/**
 * MediaMTX v1.21.4 외부 HTTP 인증 요청 본문(JSON). 판정에 쓰는 필드만 받고 나머지(protocol·query·userAgent)는 무시한다(module.md 1.4).
 * 본문 형식은 이 in 계층 타입이 맡고, app에는 {@link MediaMtxAuthRequest}로 넘긴다(backend/README.md 5장). {@link #toString()}은 비밀
 * 필드를 가린다.
 */
public record MediaMtxAuthBody(String ip, String user, String password, String token, String action, String path,
                               String id) {

    public MediaMtxAuthRequest toRequest() {
        return new MediaMtxAuthRequest(ip, user, password, token, action, path, id);
    }

    @Override
    public String toString() {
        return "MediaMtxAuthBody[ip=" + ip + ", user=" + user + ", password=***, token=***, action=" + action
                + ", path=" + path + ", id=" + id + "]";
    }
}
