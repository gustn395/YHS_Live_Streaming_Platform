package com.yhs.livestreaming.streaming.app;

/**
 * MediaMTX v1.21.4 외부 HTTP 인증 판정 입력(module.md 1.4). JSON 본문은 in 계층 {@code MediaMtxAuthBody}가 받아 이 타입으로 넘긴다.
 * WHIP {@code Authorization: Bearer}의 콜론 없는 값은 {@code token}으로 온다. {@code id}는 WHIP offer의 세션 ID이고 페이지·OPTIONS
 * 요청에는 없다. {@link #toString()}은 비밀 필드를 가린다.
 */
public record MediaMtxAuthRequest(String ip, String user, String password, String token, String action, String path,
                                  String id) {

    @Override
    public String toString() {
        return "MediaMtxAuthRequest[ip=" + ip + ", user=" + user + ", password=***, token=***, action=" + action
                + ", path=" + path + ", id=" + id + "]";
    }
}
