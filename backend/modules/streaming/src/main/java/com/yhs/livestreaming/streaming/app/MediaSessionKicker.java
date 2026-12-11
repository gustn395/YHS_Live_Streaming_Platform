package com.yhs.livestreaming.streaming.app;

import java.util.UUID;

/** 미디어 서버(MediaMTX)의 송출 연결 종료 포트(ST-D038). 구현은 out 계층이며 예상 가능한 실패는 예외 대신 결과로 돌려준다. */
public interface MediaSessionKicker {

    MediaKickResult kick(UUID connectionId);
}
