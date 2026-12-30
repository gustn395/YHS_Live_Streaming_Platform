package com.yhs.livestreaming.recording.domain;

/** 녹화 진행 단계(RC-D026 (1)). 삭제 상태는 담당 작업이 더한다. */
public enum RecordingStatus {
    /** 녹화 중이거나 포함 대상 구간이 남아 있다. 중지됐어도 "일부 녹화"면 이 상태다. */
    RECORDING,
    /** 녹화 불가가 확정됐다. 포함 대상 구간이 없다. */
    UNAVAILABLE,
    /** 후처리 중이다. 공간 부족이나 취소면 RECORDING으로 돌아간다. */
    PROCESSING,
    /** 결과 파일과 타임라인이 검증을 통과했다. 업로드는 이 상태만 대상으로 한다. */
    PROCESSED,
    /** 공개를 보류했다. 이유는 {@link HoldReason}이다. */
    WITHHELD,
    /** 처리에 실패했다. 정해진 간격으로 다시 시도한다(RC-D059). */
    FAILED,
    /** 업로드를 확인하고 공개했다(RC-D051). 늦은 파일로 유실 기준 초과가 확인되면 WITHHELD로 내린다(RC-D062). 지금 볼 수 있는지는 방송 삭제와 만료까지 함께 본다. */
    PUBLISHED
}
