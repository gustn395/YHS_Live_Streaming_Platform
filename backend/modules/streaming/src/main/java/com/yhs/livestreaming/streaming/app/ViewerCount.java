package com.yhs.livestreaming.streaming.app;

/** 시청자 수(ST-D047). */
public record ViewerCount(long broadcastId, Integer viewerCount) {
}
