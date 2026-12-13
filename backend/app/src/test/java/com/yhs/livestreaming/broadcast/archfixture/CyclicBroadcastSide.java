package com.yhs.livestreaming.broadcast.archfixture;

import com.yhs.livestreaming.streaming.archfixture.CyclicStreamingSide;

/** 테스트 전용: broadcast → streaming 참조. {@link CyclicStreamingSide}와 함께 모듈 사이 순환을 만든다(ST-T029). */
public class CyclicBroadcastSide {

    CyclicStreamingSide streaming;
}
