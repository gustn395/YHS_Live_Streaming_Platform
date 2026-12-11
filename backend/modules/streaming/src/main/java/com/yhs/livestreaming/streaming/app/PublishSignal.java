package com.yhs.livestreaming.streaming.app;

/** MediaMTX Hook이 보낸 송출 신호 원본 값. 검증은 {@link PublishSignalService}가 한다. */
public record PublishSignal(String event, String sourceType, String sourceId, String path) {
}
