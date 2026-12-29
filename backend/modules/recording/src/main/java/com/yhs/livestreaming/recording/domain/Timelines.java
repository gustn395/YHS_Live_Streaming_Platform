package com.yhs.livestreaming.recording.domain;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** 결과 영상의 위치와 실제 시각의 대응(RC-D023·RC-D041 (7)). 파일마다 이름의 시각에서 다시 시작하므로 앞 구간의 오차가 쌓이지 않는다. */
public final class Timelines {

    private Timelines() {
    }

    /**
     * @param offsets  파일의 시작(0)이 결과의 어디인지(마이크로초). 병합 결과에서 잰 값이고 파일과 순서가 같다
     * @param lengthMs 결과의 길이
     */
    public static List<TimelineEntry> of(long recordingId, List<ScannedFile> files, List<Long> offsets,
                                         long lengthMs) {
        List<TimelineEntry> timeline = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            long offset = offsets.get(i);
            long start = Math.max(0, offset);
            long end = i + 1 < files.size() ? Math.max(0, offsets.get(i + 1)) / 1_000 : lengthMs;
            timeline.add(new TimelineEntry(recordingId, i, files.get(i).segmentId(), start / 1_000, end,
                    files.get(i).startedAt().plus(start - offset, ChronoUnit.MICROS).truncatedTo(ChronoUnit.MILLIS)));
        }
        return timeline;
    }
}
