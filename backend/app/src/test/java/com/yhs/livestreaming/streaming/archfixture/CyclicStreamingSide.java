package com.yhs.livestreaming.streaming.archfixture;

import com.yhs.livestreaming.broadcast.archfixture.CyclicBroadcastSide;

/** 테스트 전용: streaming → broadcast 참조. {@link CyclicBroadcastSide}와 함께 모듈 사이 순환을 만든다(ST-T029). */
public class CyclicStreamingSide {

    CyclicBroadcastSide broadcast;
}
