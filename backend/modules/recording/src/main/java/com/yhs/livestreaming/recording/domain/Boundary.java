package com.yhs.livestreaming.recording.domain;

/** 중지할 때 정하는 경계 값(RC-D034). order는 DETERMINED일 때만 있고 마지막 포함 대상 파일의 순서 값이다. */
public record Boundary(BoundaryState state, Long order) {

    public Boundary {
        if (state == null || state == BoundaryState.NOT_REQUESTED) {
            throw new IllegalArgumentException("boundary of a stop must be NONE, UNDETERMINED or DETERMINED");
        }
        if ((order != null) != (state == BoundaryState.DETERMINED)) {
            throw new IllegalArgumentException("order is present only when DETERMINED");
        }
    }

    public static Boundary none() {
        return new Boundary(BoundaryState.NONE, null);
    }

    public static Boundary undetermined() {
        return new Boundary(BoundaryState.UNDETERMINED, null);
    }

    public static Boundary at(long order) {
        return new Boundary(BoundaryState.DETERMINED, order);
    }
}
