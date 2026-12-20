package com.yhs.livestreaming.global.auth;

/**
 * 인증 상태 저장소(Redis 등)에 접근할 수 없다. 인증을 통과시키지 않고 503으로 응답한다(G-D007, 공개 경로는 G-D018).
 * 메시지에는 접속 정보가 들어갈 수 있으므로 응답 본문에 쓰지 않는다.
 *
 * <p>이름은 로그인 세션 저장소에서 왔지만, 실제로는 member가 인증에 쓰는 모든 Redis 저장소(로그인 세션, OTP, 요청 제한,
 * OAuth state, 비밀번호 재설정 토큰 등)의 장애를 같은 503으로 바꾸는 데 쓴다. 응답 계약(503 매핑)을 바꾸지 않으려고 이름은
 * 유지한다(RF-02 F07).
 */
public class LoginSessionStoreUnavailableException extends RuntimeException {

    public LoginSessionStoreUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
