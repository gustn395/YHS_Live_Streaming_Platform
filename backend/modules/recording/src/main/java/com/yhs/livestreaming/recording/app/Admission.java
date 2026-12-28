package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.Boundary;
import com.yhs.livestreaming.recording.domain.StopReason;

/**
 * 새 녹화의 허용 여부(RC-D026 (4), RC-D035).
 *
 * @param rejection 허용하지 않는 이유. 허용이면 null
 * @param boundary  허용하지 않을 때의 경계. 제한 뒤에 시작했음이 분명하면 NONE, 가릴 수 없으면 UNDETERMINED다. 허용이면 null
 */
public record Admission(StopReason rejection, Boundary boundary) {

    public static Admission allowed() {
        return new Admission(null, null);
    }

    public static Admission rejected(StopReason reason, boolean provenNew) {
        return new Admission(reason, provenNew ? Boundary.none() : Boundary.undetermined());
    }

    public boolean isAllowed() {
        return rejection == null;
    }
}
