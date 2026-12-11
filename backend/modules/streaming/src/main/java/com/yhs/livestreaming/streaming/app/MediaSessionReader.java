package com.yhs.livestreaming.streaming.app;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 미디어 서버(MediaMTX)의 송출 연결 조회 포트. 구현은 out 계층이며 예상 가능한 조회 실패는 예외 대신 결과로 돌려준다. */
public interface MediaSessionReader {

    PublishSessionState findPublishSession(UUID connectionId);

    /**
     * 그 연결이 방송 경로의 현재 송출자인지(ST-D044). 송출자면 PUBLISHING, 조회 장애면 UNAVAILABLE, 그 밖은 UNKNOWN이다. 연결 성립은 송출자
     * 등록보다 먼저라 {@link #findPublishSession}만으로는 송출이 시작됐다고 볼 수 없다.
     */
    PublishSessionState findPathPublisher(String streamPathId, UUID connectionId);

    /**
     * 지금 송출 중인(연결이 성립한) 모든 연결 식별자(ST-D041 (2)). 시청 연결은 없다. 목록을 끝까지 읽지 못하면 비어 있다. 송출이 하나도
     * 없으면 빈 목록이다.
     */
    Optional<List<UUID>> findPublishingConnections();
}
