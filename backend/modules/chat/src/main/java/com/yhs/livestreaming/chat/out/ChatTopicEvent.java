package com.yhs.livestreaming.chat.out;

/**
 * 방송 Topic 메시지의 봉투 {@code {type, data}}(CH-D018, stomp-protocol 3.1절). 메시지·상태 알림·삭제 알림이 같은 모양을 쓴다.
 */
record ChatTopicEvent(String type, Object data) {

    static String destination(long broadcastId) {
        return "/topic/chat/" + broadcastId;
    }
}
