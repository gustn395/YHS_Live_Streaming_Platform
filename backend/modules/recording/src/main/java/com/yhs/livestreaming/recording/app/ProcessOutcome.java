package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.RecordingGap;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import java.util.List;

/**
 * 확정할 내용.
 *
 * @param holdReason 보류하지 않으면 null
 */
public record ProcessOutcome(HoldReason holdReason, RecordingResult result, List<TimelineEntry> timeline,
                             List<RecordingGap> gaps) {

    public static ProcessOutcome processed(RecordingResult result, List<TimelineEntry> timeline,
                                           List<RecordingGap> gaps) {
        return new ProcessOutcome(null, result, timeline, gaps);
    }

    public static ProcessOutcome withheld(HoldReason reason, RecordingResult result, List<RecordingGap> gaps) {
        return new ProcessOutcome(reason, result, List.of(), gaps);
    }
}
