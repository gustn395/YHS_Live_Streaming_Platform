package com.yhs.livestreaming.chat.app;

/**
 * 후원 확정 이벤트가 계약에 맞지 않는다(CH-D075). donation의 전달기가 일시 실패로 보고 다시 전달한다. 메시지에 원인 종류만 넣고 본문을 넣지 않는다.
 */
class InvalidDonationEventException extends RuntimeException {

    private final String reason;

    InvalidDonationEventException(String reason) {
        super("후원 확정 이벤트 계약 위반: " + reason);
        this.reason = reason;
    }

    String reason() {
        return reason;
    }
}
