package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 빠짐없이 읽은 송출 경로 목록. {@code publishing}과 {@code unknown}에 없는 경로는 송출이 없음을 확인한 것이다.
 *
 * @param observedAt     응답의 시각(MediaMTX 시계, 초 단위)
 * @param mediaStartedAt MediaMTX가 시작한 시각
 * @param publishing     송출 중인 경로. 키는 송출 경로 식별자다
 * @param unknown        목록에 있지만 상태를 해석하지 못한 경로
 * @param foreign        우리 형식이 아닌 경로에서 송출 중인지. 이것도 녹화되고 있을 수 있다
 */
public record PathListing(Instant observedAt, Instant mediaStartedAt, Map<String, Sighting> publishing,
                          Set<String> unknown, boolean foreign) {
}
