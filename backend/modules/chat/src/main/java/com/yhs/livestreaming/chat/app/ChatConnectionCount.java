package com.yhs.livestreaming.chat.app;

/** 채팅 접속자 수(CH-D044·CH-D047). 집계할 수 없으면 {@code connectionCount}가 null이다(CH-D048). */
public record ChatConnectionCount(long broadcastId, Long connectionCount) {
}
