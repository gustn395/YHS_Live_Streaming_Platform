package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.domain.Broadcast;

/** 방송 상세(BC-D026): 방송과 소유자 닉네임(member 공개 계약에서 조회). */
public record BroadcastDetail(Broadcast broadcast, String ownerNickname) {
}
