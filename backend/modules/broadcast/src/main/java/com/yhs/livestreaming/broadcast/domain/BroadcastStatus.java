package com.yhs.livestreaming.broadcast.domain;

/** 방송의 비즈니스 상태(docs/GLOSSARY.md "방송 상태", source-plan 3장). 실제 미디어 연결 상태와 다르다. */
public enum BroadcastStatus {
    READY,
    LIVE,
    INTERRUPTED,
    ENDED
}
