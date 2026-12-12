package com.yhs.livestreaming.streaming.app;

import java.util.OptionalInt;

/** 미디어 서버(MediaMTX)의 시청 연결 수 조회 포트(ST-D045). */
public interface MediaViewerCounter {

    OptionalInt countViewers(String streamPathId);
}
