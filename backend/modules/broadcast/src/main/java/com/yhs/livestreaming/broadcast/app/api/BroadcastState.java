package com.yhs.livestreaming.broadcast.app.api;

/** 공개 계약용 방송 상태(BC-D056). domain 상태 enum을 드러내지 않으려고 따로 두며 값은 domain과 같다(G-D015). */
public enum BroadcastState {
    READY,
    LIVE,
    INTERRUPTED,
    ENDED
}
