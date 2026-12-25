package com.yhs.livestreaming.donation.app;

import java.util.UUID;

/** 저장된 페이로드를 이벤트로 읽지 못했다(DN-D047). 페이로드 값이 새지 않게 원인 예외를 붙이지 않고 이벤트 ID, 형식 버전, 필드 이름만 담는다. */
public class UnreadableDonationEventException extends RuntimeException {

    public UnreadableDonationEventException(UUID eventId, int payloadVersion, String field) {
        super("후원 확정 이벤트를 읽을 수 없다: eventId=" + eventId + ", payloadVersion=" + payloadVersion + ", 항목=" + field);
    }
}
