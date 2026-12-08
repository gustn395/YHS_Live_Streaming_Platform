package com.yhs.livestreaming.streaming.app;

import java.util.UUID;

/** 미디어 서버(MediaMTX)의 송출 연결 조회 포트. 구현은 out 계층이며 예상 가능한 조회 실패는 예외 대신 {@link PublishSessionState#UNKNOWN}이다. */
public interface MediaSessionReader {

    PublishSessionState findPublishSession(UUID connectionId);
}
