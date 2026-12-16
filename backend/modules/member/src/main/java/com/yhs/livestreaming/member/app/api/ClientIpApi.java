package com.yhs.livestreaming.member.app.api;

import java.util.List;

/**
 * IP별 제한에 쓸 클라이언트 식별 값을 주는 공개 계약(MB-D053). 판정 규칙(MB-D050)·신뢰 프록시 설정(MB-D051)·단위(MB-D052)는 member가
 * 정하고, 회원 인증 API의 요청 제한과 같은 구현을 쓴다.
 */
public interface ClientIpApi {

    /**
     * @param remoteAddress      서버에 직접 연결한 주소({@code getRemoteAddr()})
     * @param forwardedForValues {@code X-Forwarded-For} 헤더 줄들(도착 순서, 없으면 빈 목록). 직접 연결한 주소가 신뢰 프록시일 때만 쓰인다
     * @return 같은 클라이언트로 세는 단위: IPv4는 주소, IPv6는 /64. 개인정보이므로 로그에 남기지 않는다
     */
    String rateLimitSubject(String remoteAddress, List<String> forwardedForValues);
}
