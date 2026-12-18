package com.yhs.livestreaming.chat.app;

/**
 * 구독자에게 보내려고 기다리는 작업의 수를 알려 주는 포트(CH-D062 (6)). 전송을 허용할지는 {@link ChatSendOverloadPolicy}가 정하고, 이 포트는
 * 상태만 읽는다.
 */
public interface ChatDeliveryBacklog {

    /** 지금 기다리는 작업 수(모든 방송 합계). 실행 중인 작업은 세지 않는다. 읽은 직후 바뀔 수 있다. */
    int pendingDeliveries();
}
