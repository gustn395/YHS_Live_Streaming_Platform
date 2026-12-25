package com.yhs.livestreaming.donation.app;

/** Outbox 전달을 FAILED로 끝낸 이유(DN-D046 (3)). 어느 것이든 소비자가 저장하지 않았다는 뜻은 아니다(DN-D046 (5)). */
public enum OutboxFailureReason {
    /** 새 시도를 시작할 수 있는 기한이 지났다. */
    EXPIRED,
    /** 소비자가 영구 거부했다. */
    REJECTED,
    /** 전달하기 전에 외부 전액·부분 취소가 감지됐다. */
    CANCELED
}
