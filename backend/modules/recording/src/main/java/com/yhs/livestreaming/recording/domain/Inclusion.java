package com.yhs.livestreaming.recording.domain;

/** 구간이 최종 녹화의 포함 대상인지(RC-D034). 영상이 정상인지는 뜻하지 않는다(RC-BE-04가 검증). */
public enum Inclusion {
    INCLUDED,
    EXCESS,
    UNKNOWN
}
