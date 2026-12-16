package com.yhs.livestreaming.chat.app;

import java.util.Collection;

/** 방송별 접속 기록 저장소 포트(CH-D045). 실패는 모두 {@link ChatPresenceUnavailableException}이다. */
public interface ChatPresenceStore {

    /** 그 방송의 기록을 주어진 연결로 한 번에(원자적으로) 바꾸고 만료를 새로 건다. 비어 있으면 기록을 지운다. */
    void replace(long broadcastId, Collection<String> connectionIds);

    /** 만료되지 않은 기록 수. 만료 시각이 현재 시각과 같으면 세지 않는다. */
    long count(long broadcastId);
}
