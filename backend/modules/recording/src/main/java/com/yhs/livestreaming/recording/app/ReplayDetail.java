package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.util.List;

/** 다시보기 상세와 영상 위치순 타임라인. */
public record ReplayDetail(Replay replay, List<TimelineEntry> timeline) {
}
