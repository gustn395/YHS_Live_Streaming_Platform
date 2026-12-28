package com.yhs.livestreaming.recording.domain;

/** 파일이 마감됐다고 본 근거(RC-D033). */
public enum CloseEvidence {
    /** MediaMTX 완료 Hook. */
    HOOK,
    /** 다음 구간·송출 종료·녹화 중지 확인과 크기·수정 시각의 안정. */
    INDIRECT
}
