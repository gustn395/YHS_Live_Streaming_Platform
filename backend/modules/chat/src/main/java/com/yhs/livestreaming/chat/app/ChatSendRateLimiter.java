package com.yhs.livestreaming.chat.app;

/**
 * 회원 단위 전송 제한 포트(CH-D025, CH-D026). 구현은 {@code out}의 Redis 어댑터다. 시각은 저장소(Redis 서버 시각)가 정하므로 인자로 받지
 * 않는다. 허용한 시도는 바로 기록되고 되돌리는 연산은 없다(CH-D026 (2)).
 */
public interface ChatSendRateLimiter {

    /**
     * 이 회원의 전송 시도 하나를 판정하고, 허용이면 기록한다.
     *
     * @return 허용이면 true, 한도를 넘으면 false(기록하지 않음)
     * @throws ChatSendRateLimitUnavailableException 판정할 수 없을 때(저장소 오류·예상 밖 결과). 다시 부르지 않는다
     */
    boolean tryAcquire(long memberId);
}
